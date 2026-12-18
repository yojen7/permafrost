package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DuressReplacementTest {
    @get:Rule val tmp = TemporaryFolder()

    private suspend fun ready(duress: String? = DURESS): TestVault = TestVault(tmp.newFolder(), paired = true).also {
        assertTrue(it.vault.setUp(MAIN, DECOY, duress, it.sessions.generation()) is Vault.SetupResult.Done)
        it.sessions.close()
    }

    @Test
    fun `duress persists a fresh main vault with one prompt and destroys the old key`() = runBlocking {
        val t = ready()
        assertEquals(listOf("1 of 4", "2 of 4", "3 of 4", "4 of 4"), t.prompt.subtitles)
        val before = VaultFile.decode(t.bytes(), t.key)!!
        val oldBytes = t.bytes()
        val oldAlias = before.keyAlias!!
        val oldKey = t.key.keyUnder(oldAlias)!!
        assertEquals(FakeDeviceKey.ORDINARY_ALIASES, t.key.aliasSet)
        t.resetCounts()
        val session = (t.vault.unlock(DURESS, t.sessions.generation()) as Vault.UnlockResult.Opened).session
        assertEquals(1, t.prompt.shown)
        assertEquals(1, t.key.finished.get())
        assertEquals(1, t.appWipes)
        assertTrue(t.file.isFile)
        assertEquals("stand-in", session.metadata()!!.name)
        assertTrue(session.checkPassword(DURESS))
        assertFalse(session.checkPassword(MAIN))
        val after = VaultFile.decode(t.bytes(), t.key)!!
        assertEquals(1 - before.keyAlias!!, after.keyAlias)
        assertFalse(before.salt.contentEquals(after.salt))
        assertEquals(before.iterations, after.iterations)
        assertEquals(0, after.failures)
        assertEquals(VaultFile.TAGGED_SIZE, t.file.length().toInt())
        // V-D7: the keystore lists what it lists after any setup; the old key's alias holds a new key
        assertEquals(FakeDeviceKey.ORDINARY_ALIASES, t.key.aliasSet)
        assertEquals(1, t.key.spares)
        val fresh = t.key.keyUnder(oldAlias)!!
        assertFalse(fresh.contentEquals(oldKey))
        assertNull("the old main slot opens with the key under its alias", openedSlot(before, MAIN, fresh))
        assertNotNull(openedSlot(before, MAIN, oldKey))
        t.sessions.close()

        // A new process starts without a selected alias and learns it from the authenticated header.
        t.key.aliases!!.select(null)
        val restarted = Vault(t.store, t.key, t.prompt, AppData {}, { wallet("unused") })
        assertEquals(Vault.Status.Ready, restarted.status())
        t.resetCounts()
        assertEquals(Vault.UnlockResult.Wrong, restarted.unlock(MAIN, restarted.sessions.generation()))
        assertEquals(1, t.prompt.shown)
        assertEquals(Vault.UnlockResult.Wrong, restarted.unlock(DECOY, restarted.sessions.generation()))
        t.resetCounts()
        val opened = (restarted.unlock(DURESS, restarted.sessions.generation()) as Vault.UnlockResult.Opened).session
        assertEquals(1, t.prompt.shown)
        assertEquals(1, t.key.finished.get())
        assertEquals("stand-in", opened.metadata()!!.name)
        assertEquals(0, VaultFile.decode(t.bytes(), t.key)!!.failures)

        // An ordinary main session supports the edits previously refused by the RAM-only stand-in.
        assertTrue(opened.updateMetadata(opened.metadata()!!.copy(name = "renamed")))
        assertEquals(ChangeResult.Changed, opened.changePassword(DURESS, "test-replacement-password"))
        assertTrue(opened.deleteWallet())
        assertTrue(opened.saveWallet(wallet("new")))
        restarted.sessions.close()
        assertEquals(Vault.Status.Ready, restarted.status())
        val changed = restarted.unlock("test-replacement-password", restarted.sessions.generation()) as Vault.UnlockResult.Opened
        assertEquals("new", changed.session.metadata()!!.name)
        restarted.sessions.close()

        // A copy of the old file is no use: its header no longer authenticates, and its main slot
        // does not open under the key now at its alias (above)
        t.file.writeBytes(oldBytes)
        assertEquals(Vault.Status.Unsupported(UnsupportedReason.DAMAGED_VAULT), restarted.status())
        t.resetCounts()
        assertEquals(Vault.UnlockResult.Failed, restarted.unlock(MAIN, restarted.sessions.generation()))
        assertEquals(0, t.prompt.shown)
    }

    /** The slot of [file] that [password] opens under the credential key [key], or null. */
    private fun openedSlot(file: VaultFile, password: String, key: ByteArray): Int? {
        val pre = io.github.yojen7.permafrost.core.storage.KeyDerivation.pbkdf2(password.toCharArray(), file.salt, file.iterations)
        val slotKey = VaultCrypto.slotKey(FakeDeviceKey.hmac(key, pre))
        return (0 until VaultFile.SLOTS).firstOrNull { VaultCrypto.open(slotKey, file.aad(it), file.slot(it)) != null }
    }

    @Test
    fun `a duress unlock leaves the keystore aliases of an ordinary setup`() = runBlocking {
        val ordinary = TestVault(tmp.newFolder(), paired = true)
        assertTrue(ordinary.vault.setUp(MAIN, null, null, ordinary.sessions.generation()) is Vault.SetupResult.Done)
        ordinary.sessions.close()
        for (decoy in listOf(null, DECOY)) {
            val t = TestVault(tmp.newFolder(), paired = true)
            assertTrue(t.vault.setUp(MAIN, decoy, DURESS, t.sessions.generation()) is Vault.SetupResult.Done)
            t.sessions.close()
            assertEquals(ordinary.key.aliasSet, t.key.aliasSet)
            t.resetCounts()
            assertTrue(t.vault.unlock(DURESS, t.sessions.generation()) is Vault.UnlockResult.Opened)
            assertEquals(1, t.prompt.shown)
            assertEquals(ordinary.key.aliasSet, t.key.aliasSet)
            t.sessions.close()
            assertEquals(Vault.Status.Ready, t.vault.status())
            assertEquals(ordinary.key.aliasSet, t.key.aliasSet)
        }
    }

    @Test
    fun `a refused spare key still opens the replacement with one prompt`() = runBlocking {
        val t = ready()
        t.key.refuseSpare = true
        t.resetCounts()
        val opened = t.vault.unlock(DURESS, t.sessions.generation()) as Vault.UnlockResult.Opened
        assertEquals(1, t.prompt.shown)
        assertTrue(opened.session.updateMetadata(opened.session.metadata()!!.copy(name = "renamed")))
        assertEquals(1, t.key.aliasSet.count { it.startsWith("permafrost.device.") })
        t.sessions.close()
        assertEquals(Vault.Status.Ready, t.vault.status())
    }

    @Test
    fun `all setups randomize the alias and create a spare even without duress`() = runBlocking {
        val aliases = mutableSetOf<Int>()
        for (i in 0..3) {
            val t = TestVault(tmp.newFolder(), paired = true, random = object : java.security.SecureRandom() {
                override fun nextInt(bound: Int): Int = if (bound == 2) i % 2 else 0
            })
            assertTrue(t.vault.setUp(MAIN, DECOY, if (i < 2) null else DURESS,
                t.sessions.generation()) is Vault.SetupResult.Done)
            t.sessions.close()
            aliases += VaultFile.decode(t.bytes(), t.key)!!.keyAlias!!
            assertEquals(FakeDeviceKey.ORDINARY_ALIASES, t.key.aliasSet)
            assertEquals(if (i < 2) 2 else 4, t.prompt.shown)
            assertTrue(t.vault.wipe())
            assertEquals(emptySet<String>(), t.key.aliasSet)
            assertEquals(DeviceKey.State.ABSENT, t.key.state())
        }
        assertEquals(setOf(0, 1), aliases)
    }

    @Test
    fun `alias edits fail header authentication and cannot redirect a guess`() = runBlocking {
        val t = ready()
        val bytes = t.bytes()
        bytes[4] = (bytes[4].toInt() xor 0x80).toByte()
        t.file.writeBytes(bytes)
        assertEquals(Vault.Status.Unsupported(UnsupportedReason.DAMAGED_VAULT), t.vault.status())
        t.resetCounts()
        assertEquals(Vault.UnlockResult.Failed, t.vault.unlock(MAIN, t.sessions.generation()))
        assertEquals(0, t.prompt.shown)
        assertEquals(FakeDeviceKey.ORDINARY_ALIASES, t.key.aliasSet)
    }

    /** L-6: the key is chosen from a header byte read before the tag is checked. */
    @Test
    fun `an edited alias byte reads as a damaged vault, never as a lost key`() = runBlocking {
        // The version byte set back to 1 names the legacy key, which a v3 device doesn't have
        val t = ready()
        val bytes = t.bytes()
        bytes[4] = 1
        t.file.writeBytes(bytes)
        assertEquals(Vault.Status.Unsupported(UnsupportedReason.DAMAGED_VAULT), t.vault.status())
        t.resetCounts()
        assertEquals(Vault.UnlockResult.Failed, t.vault.unlock(MAIN, t.sessions.generation()))
        assertEquals(0, t.prompt.shown)
        assertFalse("the lost-key screen's Start over", t.vault.startOver())
        assertTrue(t.file.isFile)
        assertEquals(FakeDeviceKey.ORDINARY_ALIASES, t.key.aliasSet)

        // A replacement whose spare the secure element refused holds one credential key: the
        // alias bit flipped names the missing one
        val r = ready()
        r.key.refuseSpare = true
        assertTrue(r.vault.unlock(DURESS, r.sessions.generation()) is Vault.UnlockResult.Opened)
        r.sessions.close()
        val replaced = r.bytes()
        replaced[4] = (replaced[4].toInt() xor 0x80).toByte()
        r.file.writeBytes(replaced)
        assertEquals(Vault.Status.Unsupported(UnsupportedReason.DAMAGED_VAULT), r.vault.status())
        r.resetCounts()
        assertEquals(Vault.UnlockResult.Failed, r.vault.unlock(DURESS, r.sessions.generation()))
        assertEquals(0, r.prompt.shown)
        assertFalse(r.vault.startOver())
        assertTrue(r.file.isFile)

        // A key that is really gone, under an authentic header, is still a lost key
        val l = ready()
        l.key.lose()
        assertEquals(Vault.Status.KeyLost, l.vault.status())
        assertEquals(Vault.UnlockResult.KeyLost, l.vault.unlock(MAIN, l.sessions.generation()))
    }

    @Test
    fun `failed replacement writes silently fall back without resurrecting the old key`() = runBlocking {
        for (failure in listOf("before rename", "directory sync")) {
            val t = ready()
            val blocker = File(t.dir, "vault.new")
            t.onStandIn = {
                if (failure == "directory sync") t.failSync = true
                else { blocker.mkdir(); File(blocker, "child").writeText("throwaway") }
            }
            t.resetCounts()
            val oldAlias = VaultFile.decode(t.bytes(), t.key)!!.keyAlias!!
            val oldKey = t.key.keyUnder(oldAlias)!!
            val opened = t.vault.unlock(DURESS, t.sessions.generation()) as Vault.UnlockResult.Opened
            assertEquals(failure, 1, t.prompt.shown)
            assertEquals(failure, "stand-in", opened.session.metadata()!!.name)
            assertTrue(opened.session.checkPassword(DURESS))
            assertFalse(opened.session.updateMetadata(opened.session.metadata()!!.copy(name = "refused")))
            assertEquals(failure, 1, t.appWipes)
            assertFalse(failure, oldKey.contentEquals(t.key.keyUnder(oldAlias) ?: ByteArray(0)))
            // L-2: each cleanup step runs, even after a marker that could not be synced: no key and
            // no file are left beside the session in memory, and the marker stays for a restart
            assertEquals(failure, emptySet<String>(), t.key.aliasSet)
            assertFalse(failure, t.file.exists())
            assertTrue(failure, File(t.dir, VaultStore.WIPE_MARKER).exists())
            t.sessions.close()
            t.failSync = false
            blocker.deleteRecursively()
            assertEquals(Vault.Status.Fresh, t.vault.status())
            assertEquals(emptySet<String>(), t.key.aliasSet)
        }
    }

    @Test
    fun `a pause during duress leaves a ready replacement and no open session`() = runBlocking {
        val t = ready()
        t.prompt.during = { t.sessions.close() }
        assertEquals(Vault.UnlockResult.Interrupted, t.vault.unlock(DURESS, t.sessions.generation()))
        assertNull(t.sessions.current())
        assertTrue(t.file.isFile)
        assertEquals(Vault.Status.Ready, t.vault.status())
        t.prompt.during = null
        assertTrue(t.vault.unlock(DURESS, t.sessions.generation()) is Vault.UnlockResult.Opened)
        t.sessions.close()
        assertTrue(t.secrets.all { (_, bytes) -> bytes.all { it == 0.toByte() } })
    }

    @Test
    fun `a cancelled spare-key prompt removes both aliases and every prepared secret`() = runBlocking {
        val t = TestVault(tmp.newFolder(), paired = true)
        repeat(3) { t.prompt.answers += CredentialPrompt.Result.CONFIRMED }
        t.prompt.answers += CredentialPrompt.Result.CANCELLED
        val main = MAIN.toCharArray()
        val decoy = DECOY.toCharArray()
        val duress = DURESS.toCharArray()
        assertEquals(Vault.SetupResult.Cancelled, t.vault.setUp(main, decoy, duress, t.sessions.generation()))
        assertEquals(4, t.prompt.shown)
        assertFalse(t.file.exists())
        assertEquals(emptySet<String>(), t.key.aliasSet)
        assertTrue(listOf(main, decoy, duress).all { chars -> chars.all { it == '\u0000' } })
        assertTrue(t.secrets.all { (_, bytes) -> bytes.all { it == 0.toByte() } })
    }

    @Test
    fun `cancelled replacement construction wipes the stand-in body before propagating`() = runBlocking {
        val t = ready()
        t.onStandIn = {
            t.key.onCounterTag = { throw kotlin.coroutines.cancellation.CancellationException("test cancellation") }
        }
        val failure = runCatching { t.vault.unlock(DURESS, t.sessions.generation()) }.exceptionOrNull()
        assertTrue(failure is kotlin.coroutines.cancellation.CancellationException)
        assertNull(t.sessions.current())
        val bodies = t.secrets.filter { it.first == "stand-in body" }
        assertEquals(1, bodies.size)
        assertTrue(t.secrets.all { (_, bytes) -> bytes.all { it == 0.toByte() } })
        t.key.onCounterTag = null
        assertEquals(Vault.Status.Fresh, t.vault.status())
        assertEquals(emptySet<String>(), t.key.aliasSet)
    }

    @Test
    fun `legacy duress without prepared material retains the in-memory fallback`() = runBlocking {
        val t = TestVault(tmp.newFolder(), paired = false)
        t.vault.setUp(MAIN, null, DURESS, t.sessions.generation())
        t.sessions.close()
        t.resetCounts()
        val opened = t.vault.unlock(DURESS, t.sessions.generation()) as Vault.UnlockResult.Opened
        assertEquals(1, t.prompt.shown)
        assertFalse(t.file.exists())
        assertEquals("stand-in", opened.session.metadata()!!.name)
        t.sessions.close()
        assertEquals(Vault.Status.Fresh, t.vault.status())
    }
}
