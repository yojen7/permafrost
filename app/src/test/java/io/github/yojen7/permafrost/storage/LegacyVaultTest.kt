package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.DeviceKey
import io.github.yojen7.permafrost.core.storage.Vault.SetupResult
import io.github.yojen7.permafrost.core.storage.Vault.Status
import io.github.yojen7.permafrost.core.storage.Vault.UnlockResult
import io.github.yojen7.permafrost.core.storage.VaultSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The legacy suite (V-D9): a vault with one device key and a v1 or v2 file, as set up before F-139
 * and still opened by this app. Its duress unlock wipes and keeps the stand-in in memory only, with
 * no file behind it; setup asks once per password. VaultTest and the rest run the v3 format every
 * setup now writes; these are the tests whose answer differs, kept here on the legacy key. The v1
 * and v2 golden vectors (VaultCryptoTest), the equivalence corpus and the legacy cases of
 * DuressReplacementTest and DuressInputEnvironmentTest also run on it.
 */
class LegacyVaultTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var t: TestVault

    @Before
    fun setUp() {
        t = TestVault(tmp.newFolder(), paired = false)
    }

    private fun setup(main: String = MAIN, decoy: String? = null, duress: String? = null): SetupResult =
        runBlocking { t.vault.setUp(main, decoy, duress, t.sessions.generation()) }

    private fun unlock(password: String): UnlockResult = runBlocking { t.vault.unlock(password, t.sessions.generation()) }

    private fun opened(password: String): VaultSession {
        val r = unlock(password)
        assertTrue("$password should open a vault, got $r", r is UnlockResult.Opened)
        return (r as UnlockResult.Opened).session
    }

    private fun lock() = t.sessions.close()

    /** All three vaults, each holding a wallet named after it; locked afterwards. */
    private fun threeVaults() {
        assertTrue(setup(MAIN, DECOY, DURESS) is SetupResult.Done)
        assertTrue(t.sessions.current()!!.saveWallet(wallet("main")))
        lock()
        assertTrue(opened(DECOY).saveWallet(wallet("decoy")))
        lock()
    }

    private fun nameIn(session: VaultSession) = session.metadata()?.name

    @Test
    fun `a legacy setup writes the single-key file`() {
        assertTrue(setup(MAIN, DECOY, DURESS) is SetupResult.Done)
        assertEquals(null, t.key.aliases)
        // v2: version byte 1, the header tagged
        assertEquals(1.toByte(), t.bytes()[4])
        assertEquals(io.github.yojen7.permafrost.core.storage.VaultFile.TAGGED_SIZE, t.bytes().size)
        assertEquals(3, t.prompt.shown)
    }

    @Test
    fun `main, decoy and duress passwords open their own vaults`() {
        threeVaults()
        assertEquals("main", nameIn(opened(MAIN)))
        lock()
        assertEquals("decoy", nameIn(opened(DECOY)))
        lock()
        val duress = opened(DURESS)
        assertEquals("stand-in", nameIn(duress))
        assertFalse("the duress unlock wiped the file", t.file.exists())
        assertEquals(DeviceKey.State.ABSENT, t.key.state())
        assertEquals(1, t.standInsMade)
    }

    @Test
    fun `setup asks once per password and numbers the prompts`() {
        setup(MAIN, DECOY, DURESS)
        assertEquals(listOf("1 of 3", "2 of 3", "3 of 3"), t.prompt.subtitles)
        t = TestVault(tmp.newFolder(), paired = false)
        setup(MAIN)
        assertEquals(listOf<String?>(null), t.prompt.subtitles)
    }

    @Test
    fun `a decoy password changed to the duress password wipes at the next unlock`() {
        threeVaults()
        assertEquals(ChangeResult.Changed, runBlocking { opened(DECOY).changePassword(DECOY, DURESS) })
        lock()
        assertEquals("stand-in", nameIn(opened(DURESS)))
        assertFalse(t.file.exists())
    }

    @Test
    fun `a stand-in refuses durable edits and never recreates the device key`() {
        threeVaults()
        val session = opened(DURESS)
        assertFalse(session.updateMetadata(session.metadata()!!.copy(name = "renamed")))
        assertEquals("stand-in", nameIn(session))
        assertFalse(session.deleteWallet())
        assertFalse(session.saveWallet(wallet("again")))
        assertFalse(t.file.exists())
        assertTrue("its prompts take the duress password", session.checkPassword(DURESS))

        t.resetCounts()
        val creates = t.key.creates
        assertEquals(ChangeResult.Failed, runBlocking { session.changePassword(DURESS, "test-new-pass-1") })
        assertEquals(creates, t.key.creates)
        assertEquals(0, t.prompt.shown)
        assertTrue(session.checkPassword(DURESS))
        assertFalse(session.checkPassword("test-new-pass-1"))
        assertFalse(t.file.exists())

        lock()
        assertEquals(Status.Fresh, t.vault.status())
        assertEquals(DeviceKey.State.ABSENT, t.key.state())
    }

    @Test
    fun `a stand-in that could not be built never accepts a new wallet`() {
        threeVaults()
        t.onStandIn = { error("unavailable") }
        val session = opened(DURESS)
        assertFalse(session.hasWallet())
        assertFalse(session.saveWallet(wallet("again")))
        assertFalse(session.hasWallet())
        assertFalse(t.file.exists())
    }

    @Test
    fun `a lock during the unlock opens nothing, and a duress match still wipes`() {
        threeVaults()
        unlock(WRONG)
        t.prompt.during = { lock() }
        assertEquals(UnlockResult.Interrupted, unlock(MAIN))
        assertNull(t.sessions.current())
        assertEquals("a main match still clears the count", 0, t.failures())
        unlock(WRONG)
        assertEquals(UnlockResult.Interrupted, unlock(DECOY))
        assertEquals("a decoy match puts it back", 1, t.failures())
        assertEquals(UnlockResult.Interrupted, unlock(DURESS))
        assertFalse(t.file.exists())
        assertEquals(DeviceKey.State.ABSENT, t.key.state())
        assertNull(t.sessions.current())
    }

    @Test
    fun `a lock while the duress unlock builds its stand-in opens no session (review R1)`() {
        threeVaults()
        // MainActivity.onPause -> emergencyWipe -> Sessions.close, after the match was found
        t.onStandIn = { lock() }
        assertEquals(UnlockResult.Interrupted, unlock(DURESS))
        assertNull("no session may be open after the lock", t.sessions.current())
        assertFalse(t.sessions.isActive.value)
        assertFalse("the duress match still wiped", t.file.exists())
        assertEquals(DeviceKey.State.ABSENT, t.key.state())
    }

    @Test
    fun `a lock while the duress unlock wipes opens no session`() {
        threeVaults()
        // The wipe deletes the key first: the lock lands there, before the wipe's own close
        t.key.onDelete = { lock() }
        assertEquals(UnlockResult.Interrupted, unlock(DURESS))
        assertNull(t.sessions.current())
        assertEquals("no stand-in is built for a session that won't open", 0, t.standInsMade)
        assertFalse(t.file.exists())
    }

    @Test
    fun `after a duress unlock cut short by a lock, the next unlock finds no vault, not a lost key (review R2)`() {
        threeVaults()
        t.prompt.during = { lock() } // the app is paused as the prompt is confirmed
        assertEquals(UnlockResult.Interrupted, unlock(DURESS))
        t.prompt.during = null
        // The unlock screen may still be up; the user types again
        t.resetCounts()
        assertEquals(UnlockResult.NoVault, unlock(WRONG))
        assertEquals("nothing tried", 0, t.prompt.shown)
        assertEquals("and the status, which the app then follows, is setup", Status.Fresh, t.vault.status())
    }
}
