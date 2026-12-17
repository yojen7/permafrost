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
        assertEquals(2, t.key.aliasCount)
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
        assertEquals(1, t.key.aliasCount)
        t.key.aliases!!.select(before.keyAlias)
        assertEquals(DeviceKey.State.ABSENT, t.key.state())
        try { t.key.begin(); fail("the destroyed key began an operation") } catch (_: KeyLostException) {}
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
            assertEquals(2, t.key.aliasCount)
            assertEquals(if (i < 2) 2 else 4, t.prompt.shown)
            assertTrue(t.vault.wipe())
            assertEquals(0, t.key.aliasCount)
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
        assertEquals(2, t.key.aliasCount)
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
            val opened = t.vault.unlock(DURESS, t.sessions.generation()) as Vault.UnlockResult.Opened
            assertEquals(failure, 1, t.prompt.shown)
            assertEquals(failure, "stand-in", opened.session.metadata()!!.name)
            assertTrue(opened.session.checkPassword(DURESS))
            assertFalse(opened.session.updateMetadata(opened.session.metadata()!!.copy(name = "refused")))
            assertEquals(failure, 1, t.appWipes)
            assertTrue(failure, t.key.aliasCount <= 1)
            t.sessions.close()
            t.failSync = false
            blocker.deleteRecursively()
            assertEquals(Vault.Status.Fresh, t.vault.status())
            assertEquals(0, t.key.aliasCount)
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
        assertEquals(0, t.key.aliasCount)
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
        assertEquals(0, t.key.aliasCount)
    }

    @Test
    fun `legacy duress without prepared material retains the in-memory fallback`() = runBlocking {
        val t = TestVault(tmp.newFolder())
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
