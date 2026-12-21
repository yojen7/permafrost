package io.github.yojen7.permafrost.feature.auth

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.CredentialPrompt
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.AuthEvent
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.SetupStep
import io.github.yojen7.permafrost.storage.DECOY
import io.github.yojen7.permafrost.storage.DURESS
import io.github.yojen7.permafrost.storage.MAIN
import io.github.yojen7.permafrost.storage.TestVault
import io.github.yojen7.permafrost.storage.WRONG
import io.github.yojen7.permafrost.storage.setUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

/**
 * What setup and unlock do with the passwords they are handed. The screens give copies of their
 * fields (`SecureEditText.chars()`): every copy must be zeroed by the time the call returns,
 * whatever comes of it, and the vault must still get the password that was typed. Over the JVM
 * vault of the storage tests: an in-memory device key and a credential prompt that answers as told.
 */
class AuthViewModelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val crashes = CrashRule()

    private lateinit var t: TestVault
    private val events = ArrayList<AuthEvent>()

    @Before
    fun setUp() {
        t = TestVault(tmp.newFolder())
    }

    /** Runs [act] on a view model and returns it once everything it started has finished. */
    private fun model(act: (AuthViewModel) -> Unit): AuthViewModel = runBlocking {
        AuthViewModel(t.vault, { true }, this) { events += it }.also(act)
    }

    private fun CharArray.zeroed() = all { it == '\u0000' }

    private val none get() = CharArray(0)

    @Test
    fun `a missing counter key reroutes unlock to the damaged vault recovery`() {
        runBlocking { t.vault.setUp(MAIN, null, null, t.sessions.generation()) }
        t.sessions.close()
        t.key.missingCounter = true
        model { it.unlockWithPassword(MAIN.toCharArray()) }
        assertEquals(listOf(AuthEvent.Reroute), events)
    }

    // ---- setup --------------------------------------------------------------------------------

    @Test
    fun `setup zeroes every copy when a check fails, and nothing is asked or written`() {
        val typed = listOf("short", "short", DECOY, DECOY, DURESS, DURESS).map { it.toCharArray() }

        val m = model { it.setupPassword(typed[0], typed[1], typed[2], typed[3], typed[4], typed[5]) }

        assertTrue(typed.all { it.zeroed() })
        assertEquals("Use at least 8 characters for the password.", m.setupState.value.errorMessage)
        assertEquals(0, t.prompt.shown)
        assertFalse(t.file.exists())
        assertEquals(emptyList<AuthEvent>(), events)
    }

    @Test
    fun `setup zeroes every copy, and the vault opens with the passwords that were typed`() {
        val typed = listOf(MAIN, MAIN, DECOY, DECOY, DURESS, DURESS).map { it.toCharArray() }

        val m = model {
            it.setUseDecoy(true)
            it.setUseDuress(true)
            it.setupPassword(typed[0], typed[1], typed[2], typed[3], typed[4], typed[5])
        }

        assertTrue(typed.all { it.zeroed() })
        assertEquals(listOf<AuthEvent>(AuthEvent.SetupComplete), events)
        assertEquals("", m.setupState.value.errorMessage)
        assertEquals("one screen lock prompt for each password", 3, t.prompt.shown)
        val slots = listOf(MAIN, DECOY, DURESS).map { t.slotOf(it) }
        assertTrue("$slots", slots.all { it != null })
        assertEquals("each password has its own slot", 3, slots.distinct().size)
    }

    @Test
    fun `setup keeps a vault file it can't look up, asks nothing, and goes to the screen that says so`() {
        // A link to itself: every lookup of the file fails, so it is neither seen nor known absent
        Files.createSymbolicLink(t.file.toPath(), t.file.toPath())
        val typed = listOf(MAIN, MAIN).map { it.toCharArray() }

        model { it.setupPassword(typed[0], typed[1], none, none, none, none) }

        assertTrue(typed.all { it.zeroed() })
        assertEquals(listOf<AuthEvent>(AuthEvent.Unsupported(UnsupportedReason.VAULT_UNCHECKED)), events)
        assertTrue("the file is left as it was", Files.isSymbolicLink(t.file.toPath()))
        assertEquals("no screen lock prompt", 0, t.prompt.shown)
        assertEquals("no key made", 0, t.key.creates)
    }

    @Test
    fun `a password whose switch is off is not set, and is zeroed all the same`() {
        // The decoy fields hold the main password: refused if they counted
        val typed = listOf(MAIN, MAIN, MAIN, MAIN, DURESS, "x").map { it.toCharArray() }

        model { it.setupPassword(typed[0], typed[1], typed[2], typed[3], typed[4], typed[5]) }

        assertTrue(typed.all { it.zeroed() })
        assertEquals(listOf<AuthEvent>(AuthEvent.SetupComplete), events)
        assertEquals(1, t.prompt.shown)
        assertNotNull(t.slotOf(MAIN))
        assertEquals(null, t.slotOf(DURESS))
    }

    @Test
    fun `a cancelled screen lock prompt leaves nothing on disk, and says so`() {
        t.prompt.answers += CredentialPrompt.Result.CANCELLED
        val typed = listOf(MAIN, MAIN).map { it.toCharArray() }

        val m = model { it.setupPassword(typed[0], typed[1], none, none, none, none) }

        assertTrue(typed.all { it.zeroed() })
        assertEquals("The screen lock was cancelled, so nothing was saved. Tap Set up to try again.", m.setupState.value.errorMessage)
        assertFalse(m.setupState.value.isProcessing)
        assertEquals(emptyList<AuthEvent>(), events)
        assertFalse("no vault file", t.file.exists())
        assertEquals("no device key", null, t.key.key)
    }

    @Test
    fun `typing takes the setup error away, and so does the next try that passes the checks`() {
        val m = model { it.setupPassword("short".toCharArray(), "short".toCharArray(), none, none, none, none) }
        assertNotEquals("", m.setupState.value.errorMessage)
        m.setupTyped()
        assertEquals("", m.setupState.value.errorMessage)

        // The next try passes the checks and fails later, at the prompt: only the new message shows
        t.prompt.answers += CredentialPrompt.Result.CANCELLED
        val again = model {
            it.setupPassword("short".toCharArray(), "other".toCharArray(), none, none, none, none)
            assertEquals("Use at least 8 characters for the password.", it.setupState.value.errorMessage)
            it.setupPassword(MAIN.toCharArray(), MAIN.toCharArray(), none, none, none, none)
        }
        assertEquals("The screen lock was cancelled, so nothing was saved. Tap Set up to try again.", again.setupState.value.errorMessage)
    }

    @Test
    fun `back from the passwords returns to the warning with the optional passwords off`() {
        val m = model {
            assertFalse("nothing to go back to on the warning", it.backToWarning())
            it.confirmWarning()
            it.setUseDecoy(true)
        }
        assertEquals(SetupStep.PASSWORDS, m.setupState.value.step)

        assertTrue(m.backToWarning())

        assertEquals(AuthViewModel.SetupUiState(), m.setupState.value)
    }

    // ---- unlock -------------------------------------------------------------------------------

    private fun vault() {
        runBlocking { t.vault.setUp(MAIN, null, null, t.sessions.generation()) }
        t.sessions.close()
    }

    @Test
    fun `unlock zeroes the copy for a wrong password and for the right one`() {
        vault()
        val wrong = WRONG.toCharArray()
        val right = MAIN.toCharArray()

        val m = model { it.unlockWithPassword(wrong) }
        assertTrue(wrong.zeroed())
        assertEquals("Wrong password. Check it and try again.", m.unlockState.value.errorMessage)
        assertFalse(m.unlockState.value.isAuthenticating)
        assertEquals(emptyList<AuthEvent>(), events)

        model { it.unlockWithPassword(right) }
        assertTrue(right.zeroed())
        assertEquals(listOf<AuthEvent>(AuthEvent.UnlockSuccess), events)
        assertNotNull(t.sessions.current())
    }

    @Test
    fun `an empty password is not tried, and typing takes the error away`() {
        vault()
        val prompts = t.prompt.shown
        val m = model { it.unlockWithPassword(none) }
        assertEquals("Type your password first.", m.unlockState.value.errorMessage)
        assertEquals(prompts, t.prompt.shown)

        m.unlockTyped()
        assertEquals("", m.unlockState.value.errorMessage)
    }

    @Test
    fun `a cancelled prompt at unlock says nothing and counts nothing`() {
        vault()
        t.prompt.answers += CredentialPrompt.Result.CANCELLED
        val typed = MAIN.toCharArray()

        val m = model { it.unlockWithPassword(typed) }

        assertTrue(typed.zeroed())
        assertEquals(AuthViewModel.UnlockUiState(), m.unlockState.value)
        assertEquals(0, t.failures())
        assertEquals(emptyList<AuthEvent>(), events)
    }

    @Test
    fun `the tenth wrong password wipes, and the screen is told`() {
        vault()
        repeat(9) { i ->
            val m = model { it.unlockWithPassword("$WRONG-$i".toCharArray()) }
            assertEquals("Wrong password. Check it and try again.", m.unlockState.value.errorMessage)
        }
        assertEquals(emptyList<AuthEvent>(), events)
        assertEquals(9, t.failures())

        model { it.unlockWithPassword("$WRONG-9".toCharArray()) }

        assertEquals(listOf<AuthEvent>(AuthEvent.DataWiped), events)
        assertFalse(t.file.exists())
    }

    @Test
    fun `a wipe that unlock couldn't finish and recovery did goes where the status says, blaming no chip`() {
        vault()
        repeat(9) { i -> model { it.unlockWithPassword("$WRONG-$i".toCharArray()) } }
        // The tenth wrong password's wipe fails at the app's data; the recovery after it finishes
        t.failAppWipe = true
        var deletes = 0
        t.key.onDelete = { if (++deletes == 2) t.failAppWipe = false }

        val m = model { it.unlockWithPassword("$WRONG-9".toCharArray()) }

        assertEquals(listOf<AuthEvent>(AuthEvent.Reroute), events)
        assertEquals("", m.unlockState.value.errorMessage)
        assertEquals(Vault.Status.Fresh, t.vault.status())
    }

    @Test
    fun `a right password whose count can't be reset at the last allowed guess says the next unlock erases`() {
        vault()
        repeat(9) { i -> model { it.unlockWithPassword("$WRONG-$i".toCharArray()) } }
        // After the guess is counted, every write of the file fails
        t.key.onFinish = { java.io.File(t.dir, "vault.new").also { it.mkdir(); java.io.File(it, "block").writeText("") } }

        val m = model { it.unlockWithPassword(MAIN.toCharArray()) }

        val error = m.unlockState.value.errorMessage
        assertTrue(error, "the next unlock erases everything" in error)
        assertFalse(error, "try again" in error.lowercase())
        assertFalse(m.unlockState.value.isAuthenticating)
        assertEquals(emptyList<AuthEvent>(), events)
        assertEquals(null, t.sessions.current())
    }

    // ---- a launch queued inside a running step, and a cancelled unlock or setup ----

    @Test
    fun `unlock launched from inside a running step passes the real password when active and zeroes when cancelled`() {
        vault()

        // Active: queued behind an outer step on mainImmediate, runs once the outer step ends
        t.pbkdf2Snapshots.clear()
        val activeLoop = TestLoop(immediate = true)
        val activeScope = Scope(activeLoop)
        val activeModel = AuthViewModel(t.vault, { true }, activeScope) { events += it }
        val pw = MAIN.toCharArray()
        activeScope.launch {
            activeModel.unlockWithPassword(pw)
            assertFalse("must not be zeroed while queued behind the running step", pw.zeroed())
        }
        activeLoop.runUntil { !activeScope.job.hasChildren }
        assertEquals("vault received the real password", listOf(MAIN), t.pbkdf2Snapshots.map(::String))
        assertTrue("zeroed once unlock finished", pw.zeroed())
        assertEquals(listOf<AuthEvent>(AuthEvent.UnlockSuccess), events)
        assertNotNull(t.sessions.current())

        // Cancelled before the queued step starts: never runs PBKDF2, still zeroes the array
        t.sessions.close()
        t.resetCounts()
        events.clear()
        val cancelLoop = TestLoop(immediate = true)
        val cancelScope = Scope(cancelLoop)
        val cancelModel = AuthViewModel(t.vault, { true }, cancelScope) { events += it }
        val cancelledPw = MAIN.toCharArray()
        cancelScope.launch {
            cancelModel.unlockWithPassword(cancelledPw)
            cancelScope.cancel()
        }
        cancelLoop.runUntilIdle()
        assertTrue("zeroed even though the queued block never started", cancelledPw.zeroed())
        assertEquals(0, t.pbkdf2Calls.get())
        assertEquals(emptyList<AuthEvent>(), events)
    }

    @Test
    fun `setup launched from inside a running step passes real passwords when active and zeroes when cancelled`() {
        // Cancelled before the queued step starts
        val cancelLoop = TestLoop(immediate = true)
        val cancelScope = Scope(cancelLoop)
        val cancelModel = AuthViewModel(t.vault, { true }, cancelScope) { events += it }
        cancelModel.setUseDecoy(true)
        val cancelled = listOf(MAIN, MAIN, DECOY, DECOY, "", "").map { it.toCharArray() }
        cancelScope.launch {
            cancelModel.setupPassword(cancelled[0], cancelled[1], cancelled[2], cancelled[3], cancelled[4], cancelled[5])
            cancelScope.cancel()
        }
        cancelLoop.runUntilIdle()
        assertTrue("all six arrays zeroed even though queued setup never started", cancelled.all { it.zeroed() })
        assertEquals(0, t.pbkdf2Calls.get())
        assertFalse(t.file.exists())

        // Active: runs after outer step ends and creates a real vault
        t.pbkdf2Snapshots.clear()
        val activeLoop = TestLoop(immediate = true)
        val activeScope = Scope(activeLoop)
        val activeModel = AuthViewModel(t.vault, { true }, activeScope) { events += it }
        val active = listOf(MAIN, MAIN, "", "", "", "").map { it.toCharArray() }
        activeScope.launch {
            activeModel.setupPassword(active[0], active[1], active[2], active[3], active[4], active[5])
            assertFalse("main password stays intact until queued setup runs", active[0].zeroed())
        }
        activeLoop.runUntil { !activeScope.job.hasChildren }
        assertEquals("vault received the real setup password", listOf(MAIN), t.pbkdf2Snapshots.map(::String))
        assertTrue(active.all { it.zeroed() })
        assertEquals(listOf<AuthEvent>(AuthEvent.SetupComplete), events)
        assertNotNull(t.slotOf(MAIN))
    }

    @Test
    fun `an unlock whose scope is cancelled while finishing closes the session it opened`() {
        vault()
        val loop = TestLoop(immediate = true)
        val scope = Scope(loop)
        val m = AuthViewModel(t.vault, { true }, scope) { events += it }
        // Cancel the screen's scope (not sessions.close()) during device-key finish so vault.unlock
        // still succeeds and opens a session before returning into the cancelled withContext
        t.key.onFinish = { scope.cancel() }
        val pw = MAIN.toCharArray()
        m.unlockWithPassword(pw)
        loop.runUntil { !scope.job.hasChildren }
        t.key.onFinish = null

        assertTrue(pw.zeroed())
        assertEquals("UnlockSuccess must not fire", emptyList<AuthEvent>(), events)
        assertEquals("session opened for a cancelled unlock must be closed", null, t.sessions.current())
        assertFalse(t.sessions.isActive.value)
    }

    @Test
    fun `a setup whose scope is cancelled while finishing closes the session it opened`() {
        val loop = TestLoop(immediate = true)
        val scope = Scope(loop)
        val m = AuthViewModel(t.vault, { true }, scope) { events += it }
        t.key.onFinish = { scope.cancel() }
        val typed = listOf(MAIN, MAIN).map { it.toCharArray() }
        m.setupPassword(typed[0], typed[1], none, none, none, none)
        loop.runUntil { !scope.job.hasChildren }
        t.key.onFinish = null

        assertTrue(typed.all { it.zeroed() })
        assertEquals("SetupComplete must not fire", emptyList<AuthEvent>(), events)
        assertEquals("session opened for a cancelled setup must be closed", null, t.sessions.current())
        assertFalse(t.sessions.isActive.value)
    }

    // ---- a password no vault can have is refused before the vault ----------------------------

    @Test
    fun `unlock refuses a password that isn't printable ASCII with the password rule, counts no failure, and zeroes the copy`() {
        vault()
        t.resetCounts()
        val promptsBefore = t.prompt.shown
        for (text in listOf("bad-\uD83D-pass", "p\u00e4ssw\u00f6rd-1", "it\u2019s-my-pass")) {
            val bad = text.toCharArray()

            val m = model { it.unlockWithPassword(bad) }

            assertTrue(text, bad.zeroed())
            assertEquals(text, Vault.PASSWORD_CHARACTERS, m.unlockState.value.errorMessage)
            assertFalse(m.unlockState.value.isAuthenticating)
        }
        assertEquals("no failure counted", 0, t.failures())
        assertEquals("no screen lock prompt shown", promptsBefore, t.prompt.shown)
        assertEquals("PBKDF2 never started", 0, t.pbkdf2Calls.get())
        assertEquals(emptyList<AuthEvent>(), events)
    }

    @Test
    fun `setup refuses an unpaired surrogate in main, decoy or duress, zeroes all copies, and touches no vault`() {
        val bad = "bad-\uDD11-pass"
        val mainBad = listOf(bad, bad, "", "", "", "").map { it.toCharArray() }
        val m1 = model { it.setupPassword(mainBad[0], mainBad[1], mainBad[2], mainBad[3], mainBad[4], mainBad[5]) }
        assertTrue(mainBad.all { it.zeroed() })
        assertEquals(Vault.PASSWORD_CHARACTERS, m1.setupState.value.errorMessage)
        assertEquals(0, t.prompt.shown)
        assertEquals(0, t.pbkdf2Calls.get())
        assertFalse(t.file.exists())

        val decoyBad = listOf(MAIN, MAIN, bad, bad, "", "").map { it.toCharArray() }
        val m2 = model {
            it.setUseDecoy(true)
            it.setupPassword(decoyBad[0], decoyBad[1], decoyBad[2], decoyBad[3], decoyBad[4], decoyBad[5])
        }
        assertTrue(decoyBad.all { it.zeroed() })
        assertEquals(Vault.PASSWORD_CHARACTERS, m2.setupState.value.errorMessage)
        assertEquals(0, t.prompt.shown)
        assertEquals(0, t.pbkdf2Calls.get())
        assertFalse(t.file.exists())
        assertEquals(emptyList<AuthEvent>(), events)
    }
}
