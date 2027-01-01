package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.AppData
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.CredentialPrompt
import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.storage.Role
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.Vault.SetupResult
import io.github.yojen7.permafrost.core.storage.Vault.Status
import io.github.yojen7.permafrost.core.storage.Vault.UnlockResult
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.core.storage.VaultFile
import io.github.yojen7.permafrost.core.storage.VaultSession
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The duress password, a decoy that destroys its siblings: setup seals the stand-in wallet into the
 * duress slot, and a duress unlock writes the file once, every other slot random bytes and the count
 * zero, and opens its own slot once that write is durable.
 */
class DuressTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var t: TestVault

    @Before
    fun setUp() {
        t = TestVault(tmp.newFolder())
    }

    private fun setup(main: String, decoy: String?, duress: String?) =
        runBlocking { t.vault.setUp(main, decoy, duress, t.sessions.generation()) }

    private fun unlock(password: String) = runBlocking { t.vault.unlock(password, t.sessions.generation()) }

    private fun opened(password: String): VaultSession {
        val r = unlock(password)
        assertTrue("$password should open a vault, got $r", r is UnlockResult.Opened)
        return (r as UnlockResult.Opened).session
    }

    private fun lock() = t.sessions.close()

    private fun header() = VaultFile.decode(t.bytes(), t.key)!!

    /** Main and decoy, each with a wallet, and duress; locked. */
    private fun threeVaults() {
        assertTrue(setup(MAIN, DECOY, DURESS) is SetupResult.Done)
        assertTrue(t.sessions.current()!!.saveWallet(wallet("main")))
        lock()
        assertTrue(opened(DECOY).saveWallet(wallet("decoy")))
        lock()
    }

    /** The role and wallet name [password]'s slot holds, opened here from the fake key. */
    private fun content(password: String): Pair<Role, String?>? {
        val f = header()
        val index = t.slotOf(password) ?: return null
        val pre = KeyDerivation.pbkdf2(password.toCharArray(), f.salt, f.iterations)
        val key = VaultCrypto.slotKey(FakeDeviceKey.hmac(t.key.key!!, pre))
        val (role, body) = VaultCrypto.parsePayload(VaultCrypto.open(key, f.aad(index), f.slot(index))!!)!!
        return role to VaultCrypto.metadata(body)?.name
    }

    private fun others(slot: Int) = (0 until VaultFile.SLOTS).filter { it != slot }.associateWith { t.slotBytes(it) }

    @Test
    fun `setup makes the stand-in once and seals it in the duress slot, with one prompt per password`() {
        threeVaults()
        assertEquals(listOf("Password 1 of 3", "Password 2 of 3", "Password 3 of 3"), t.prompt.subtitles.take(3))
        assertEquals(1, t.standInsMade)
        assertEquals(Role.DURESS to "stand-in", content(DURESS))
        assertEquals(Role.MAIN to "main", content(MAIN))
        // Without a duress password none is made
        t = TestVault(tmp.newFolder())
        assertTrue(setup(MAIN, DECOY, null) is SetupResult.Done)
        assertEquals(0, t.standInsMade)
    }

    @Test
    fun `a duress unlock opens the stand-in with one prompt, and destroys the other slots and nothing else`() {
        threeVaults()
        repeat(2) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
        val before = header()
        val slot = t.slotOf(DURESS)!!
        val own = t.slotBytes(slot)
        val siblings = others(slot)
        val aliases = t.key.aliasSet
        val deletes = t.key.deletes
        t.resetCounts()
        val session = opened(DURESS)
        assertEquals(1, t.prompt.shown)
        assertEquals(1, t.key.finished.get())
        assertEquals("stand-in", session.metadata()!!.name)
        assertEquals("made at setup only", 1, t.standInsMade)
        assertTrue(session.checkPassword(DURESS))

        val after = header()
        assertEquals(0, after.failures)
        assertArrayEquals(before.salt, after.salt)
        assertEquals(before.iterations, after.iterations)
        assertArrayEquals("its own slot is kept", own, t.slotBytes(slot))
        siblings.forEach { (i, bytes) -> assertFalse("slot $i", bytes.contentEquals(t.slotBytes(i))) }
        assertNull(t.slotOf(MAIN))
        assertNull(t.slotOf(DECOY))
        // No key deleted or made, no app file cleared, no wipe begun
        assertEquals(deletes, t.key.deletes)
        assertEquals(aliases, t.key.aliasSet)
        assertEquals(0, t.appWipes)
        assertFalse(t.store.wipePending())

        lock()
        assertEquals(Status.Ready, t.vault.status())
        assertEquals(UnlockResult.Wrong, unlock(MAIN))
        assertEquals(UnlockResult.Wrong, unlock(DECOY))
    }

    @Test
    fun `the duress vault is an ordinary vault from then on`() {
        threeVaults()
        val id = opened(DURESS).metadata()!!.id
        lock()
        val slot = t.slotOf(DURESS)!!
        val siblings = others(slot)
        assertEquals(UnlockResult.Wrong, unlock(WRONG))
        val again = opened(DURESS)
        assertEquals(id, again.metadata()!!.id)
        assertEquals(0, header().failures)
        siblings.forEach { (i, bytes) -> assertFalse("slot $i written again", bytes.contentEquals(t.slotBytes(i))) }
        assertTrue(again.updateMetadata(again.metadata()!!.copy(name = "renamed")))
        assertEquals(ChangeResult.Changed, runBlocking { again.changePassword(DURESS, "test-new-duress-1") })
        assertTrue(again.deleteWallet())
        assertTrue(again.saveWallet(wallet("new")))
        lock()

        // A new process reads the same vault
        val restarted = Vault(t.store, t.key, t.prompt, AppData {}, { null })
        assertEquals(Status.Ready, restarted.status())
        val s = runBlocking { restarted.unlock("test-new-duress-1", restarted.sessions.generation()) }
        assertEquals("new", (s as UnlockResult.Opened).session.metadata()!!.name)
    }

    @Test
    fun `a duress write cut short opens nothing, and leaves the old file or the new one`() {
        // Before the rename: the file the guess was reserved in stays, and the main password still
        // opens it (the documented crash window); the next duress unlock writes again
        threeVaults()
        var reserved: ByteArray? = null
        var blocker: File? = null
        t.key.onFinish = {
            reserved = t.bytes()
            blocker = File(t.dir, "vault.new").also { it.mkdir(); File(it, "block").writeText("") }
        }
        assertEquals(UnlockResult.Failed, unlock(DURESS))
        assertNull(t.sessions.current())
        assertArrayEquals(reserved, t.bytes())
        t.key.onFinish = null
        blocker!!.deleteRecursively()
        assertEquals("main", opened(MAIN).metadata()!!.name)
        lock()
        assertEquals("stand-in", opened(DURESS).metadata()!!.name)
        lock()
        assertEquals(UnlockResult.Wrong, unlock(MAIN))

        // Renamed, the directory not synced: nothing opens, and the new file is there
        t = TestVault(tmp.newFolder())
        threeVaults()
        t.key.onFinish = { t.failSync = true }
        assertEquals(UnlockResult.Failed, unlock(DURESS))
        assertNull(t.sessions.current())
        t.key.onFinish = null
        t.failSync = false
        assertNull(t.slotOf(MAIN))
        assertEquals(0, header().failures)
        assertEquals(UnlockResult.Wrong, unlock(MAIN))
        assertEquals("stand-in", opened(DURESS).metadata()!!.name)

        // A complete temporary file beside the vault, its rename never made, goes at the next read
        t = TestVault(tmp.newFolder())
        threeVaults()
        val pending = File(t.dir, "vault.new")
        pending.writeBytes(t.bytes())
        assertEquals("main", opened(MAIN).metadata()!!.name)
        assertFalse(pending.exists())
    }

    @Test
    fun `a duress unlock whose directory sync fails once writes again, and opens`() {
        for (wrong in listOf(0, Vault.MAX_FAILURES - 1)) {
            t = TestVault(tmp.newFolder())
            threeVaults()
            repeat(wrong) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
            t.key.onFinish = { t.failNextSync = true }
            assertEquals("stand-in", opened(DURESS).metadata()!!.name)
            assertFalse("the sync failed", t.failNextSync)
            assertNull(t.slotOf(MAIN))
            assertNull(t.slotOf(DECOY))
            assertEquals(0, header().failures)
        }
    }

    @Test
    fun `a duress unlock that can't sync after nine wrong passwords doesn't say that the next one wipes`() {
        threeVaults()
        repeat(Vault.MAX_FAILURES - 1) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
        t.key.onFinish = { t.failSync = true }
        assertEquals(UnlockResult.Failed, unlock(DURESS))
        assertNull(t.sessions.current())
        assertEquals(0, header().failures)
    }

    @Test
    fun `a lock during a duress unlock opens nothing, and the other slots are destroyed all the same`() {
        for (lockAt in listOf("prompt", "slot trial")) {
            t = TestVault(tmp.newFolder())
            threeVaults()
            if (lockAt == "prompt") t.prompt.during = { lock() } else t.onSlotTrial = { lock() }
            assertEquals(lockAt, UnlockResult.Interrupted, unlock(DURESS))
            t.prompt.during = null
            t.onSlotTrial = null
            assertNull(lockAt, t.sessions.current())
            assertNull(lockAt, t.slotOf(MAIN))
            assertEquals(lockAt, 0, header().failures)
            assertEquals(lockAt, Status.Ready, t.vault.status())
            // The next unlock is an ordinary one: one prompt, and the main password counts as wrong
            t.resetCounts()
            assertEquals(lockAt, UnlockResult.Wrong, unlock(MAIN))
            assertEquals(lockAt, 1, t.prompt.shown)
            assertEquals(lockAt, 1, header().failures)
            assertEquals(lockAt, "stand-in", opened(DURESS).metadata()!!.name)
            lock()
            assertTrue(lockAt, t.secrets.all { (_, bytes) -> bytes.all { it == 0.toByte() } })
        }
    }

    @Test
    fun `a duress unlock after nine wrong passwords opens, and the count starts again`() {
        threeVaults()
        repeat(Vault.MAX_FAILURES - 1) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
        assertEquals("stand-in", opened(DURESS).metadata()!!.name)
        assertEquals(0, header().failures)
        lock()
        repeat(Vault.MAX_FAILURES - 1) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
        assertEquals(UnlockResult.Wiped, unlock(WRONG))
        assertFalse(t.file.exists())
    }

    @Test
    fun `setup fails, before any prompt, when no stand-in can be made`() {
        t.onStandIn = { error("unavailable") }
        assertEquals(SetupResult.Failed, setup(MAIN, DECOY, DURESS))
        assertEquals(0, t.prompt.shown)
        assertFalse(t.file.exists())
        assertEquals(emptySet<String>(), t.key.aliasSet)
        assertNull(t.sessions.current())
    }

    @Test
    fun `a setup cancelled at the duress prompt leaves no key, no file and no secret`() {
        repeat(2) { t.prompt.answers += CredentialPrompt.Result.CONFIRMED }
        t.prompt.answers += CredentialPrompt.Result.CANCELLED
        val passwords = listOf(MAIN, DECOY, DURESS).map { it.toCharArray() }
        assertEquals(SetupResult.Cancelled, runBlocking { t.vault.setUp(passwords[0], passwords[1], passwords[2], t.sessions.generation()) })
        assertEquals(3, t.prompt.shown)
        assertFalse(t.file.exists())
        assertEquals(emptySet<String>(), t.key.aliasSet)
        assertTrue(passwords.all { chars -> chars.all { it == '\u0000' } })
        assertTrue(t.secrets.any { it.first == "stand-in body" })
        assertTrue(t.secrets.all { (_, bytes) -> bytes.all { it == 0.toByte() } })
    }
}
