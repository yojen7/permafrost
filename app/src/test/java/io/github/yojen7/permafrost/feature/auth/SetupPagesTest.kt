package io.github.yojen7.permafrost.feature.auth

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.CredentialPrompt
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.AuthEvent
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.SetupStep
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.SetupUiState
import io.github.yojen7.permafrost.storage.DECOY
import io.github.yojen7.permafrost.storage.DURESS
import io.github.yojen7.permafrost.storage.MAIN
import io.github.yojen7.permafrost.storage.TestVault
import io.github.yojen7.permafrost.storage.WRONG
import io.github.yojen7.permafrost.storage.unlock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Setup's three pages, however they are walked: only what was typed and seen becomes a password, and
 * nothing is asked or written before "Set up". Six texts stand for the screen's fields, wiped when
 * the screen wipes its own.
 */
class SetupPagesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val crashes = CrashRule()

    private lateinit var t: TestVault
    private val events = ArrayList<AuthEvent>()
    private val loop = TestLoop(immediate = true)
    private val scope = Scope(loop)
    private var time = 1_000_000L
    private lateinit var model: AuthViewModel

    private val fields = Array(6) { "" }
    private val copies = ArrayList<CharArray>()

    private val state: SetupUiState get() = model.setupState.value

    @Before
    fun `setup opens`() {
        t = TestVault(tmp.newFolder())
        model = AuthViewModel(t.vault, { true }, scope, { time }) { events += it }
    }

    /** A tap on the page's button, so long [after] the one before; what it starts is done as this returns. */
    private fun next(after: Long = 2_000) {
        time += after
        model.setupNext { fields.map { it.toCharArray() }.also { copies += it } }
        loop.runUntil { !state.isProcessing }
    }

    private fun type(first: Int, vararg texts: String) {
        texts.forEachIndexed { i, text -> fields[first + i] = text }
        model.setupTyped()
    }

    private fun back() {
        model.setupBack()
        if (state.step == SetupStep.WARNING) fields.fill("")
    }

    /** The app goes to the background. */
    private fun leave() {
        t.sessions.close()
        model.setupLeft()
        fields.fill("")
    }

    /** To the last page, with the app password typed on the way. */
    private fun toExtra() {
        next()
        type(0, MAIN, MAIN)
        next()
        assertEquals(SetupStep.EXTRA, state.step)
    }

    private fun assertRefused(field: Int, message: String) {
        assertEquals(SetupError(message, field), state.error)
        assertEquals("no screen lock prompt", 0, t.prompt.shown)
        assertFalse(t.file.exists())
        assertEquals(emptyList<AuthEvent>(), events)
    }

    /** Setup is over, and the vault opens with [passwords] and with none of [others]. */
    private fun assertSetUp(passwords: List<String>, others: List<String>) {
        assertEquals(listOf<AuthEvent>(AuthEvent.SetupComplete), events)
        assertEquals("one screen lock prompt for each password", passwords.size, t.prompt.shown)
        for (password in passwords) assertNotNull(password, t.slotOf(password))
        for (password in others) assertNull(password, t.slotOf(password))
    }

    @After
    fun `every copy taken from the fields is zeroed`() {
        scope.cancel()
        assertTrue(copies.all { copy -> copy.all { it == '\u0000' } })
    }

    @Test
    fun `the pages in order, with all three passwords`() {
        assertEquals(SetupStep.WARNING, state.step)
        toExtra()
        model.setUseDecoy(true)
        model.setUseDuress(true)
        type(2, DECOY, DECOY, DURESS, DURESS)
        assertEquals("nothing is asked before the last page's button", 0, t.prompt.shown)
        next()
        assertSetUp(listOf(MAIN, DECOY, DURESS), others = emptyList())

        // Each is what its card said: the decoy erases nothing, the duress password the wallets
        for ((password, erases) in listOf(DECOY to false, DURESS to true)) {
            t.sessions.close()
            runBlocking { t.vault.unlock(password, t.sessions.generation()) }
            assertEquals(password, erases, t.slotOf(MAIN) == null)
        }
    }

    @Test
    fun `a second quick tap passes no page unread and sets nothing up`() {
        next(after = 100)
        assertEquals("a tap meant for the screen before setup", SetupStep.WARNING, state.step)

        next()
        type(0, MAIN, MAIN)
        next(after = 100)
        next(after = 399)
        assertEquals(SetupStep.PASSWORD, state.step)
        assertNull("not even an error", state.error)

        next()
        assertEquals(SetupStep.EXTRA, state.step)
        next(after = 100)
        next(after = 399)
        assertEquals(SetupStep.EXTRA, state.step)
        assertEquals(0, t.prompt.shown)
        assertEquals("no copy is taken for nothing", 6, copies.size)

        next(after = 1)
        assertSetUp(listOf(MAIN), others = emptyList())
    }

    @Test
    fun `a wrong repeat stays on its page, under its field, until it is corrected`() {
        next()
        type(0, MAIN, WRONG)
        next()
        assertEquals(SetupStep.PASSWORD, state.step)
        assertRefused(1, "The two app passwords don't match.")
        type(1, MAIN)
        assertNull("typing takes it away", state.error)
        next()

        model.setUseDecoy(true)
        model.setUseDuress(true)
        type(2, DECOY, WRONG, DURESS, DURESS)
        next()
        assertRefused(3, "The two decoy passwords don't match.")
        type(2, DECOY, DECOY, DURESS, WRONG)
        next()
        assertRefused(5, "The two duress passwords don't match.")
        assertEquals(SetupStep.EXTRA, state.step)

        type(5, DURESS)
        next()
        assertSetUp(listOf(MAIN, DECOY, DURESS), others = listOf(WRONG))
    }

    @Test
    fun `back from the last page and on again keeps what was typed and switched on`() {
        toExtra()
        model.setUseDecoy(true)
        type(2, DECOY, DECOY)
        back()
        assertEquals(SetupUiState(SetupStep.PASSWORD, useDecoy = true), state)
        next()
        assertEquals(SetupUiState(SetupStep.EXTRA, useDecoy = true), state)
        next()
        assertSetUp(listOf(MAIN, DECOY), others = emptyList())
    }

    @Test
    fun `an app password changed on the way back is checked against the others`() {
        toExtra()
        model.setUseDuress(true)
        type(4, DURESS, DURESS)
        back()
        type(0, DURESS, DURESS)
        next()
        assertEquals("its own page looks at it alone", SetupStep.EXTRA, state.step)
        next()
        assertRefused(4, "Keep your passwords different.")

        back()
        type(0, WRONG, WRONG)
        next()
        next()
        assertSetUp(listOf(WRONG, DURESS), others = listOf(MAIN))
    }

    @Test
    fun `a password switched on and off again is not set, and switched on once more has to be typed`() {
        toExtra()
        model.setUseDecoy(true)
        type(2, DECOY, DECOY)
        model.setUseDecoy(false)
        fields.fill("", 2, 4)
        model.setUseDecoy(true)
        next()
        assertRefused(2, "Use at least 8 characters for the decoy password.")

        model.setUseDecoy(false)
        assertNull("the error goes with the field", state.error)
        next()
        assertSetUp(listOf(MAIN), others = listOf(DECOY))
    }

    @Test
    fun `leaving the app on the last page goes back to the app password, and drops no extra password silently`() {
        toExtra()
        model.setUseDecoy(true)
        type(2, DECOY, DECOY)
        leave()
        assertEquals(SetupUiState(SetupStep.PASSWORD, useDecoy = true), state)

        next()
        assertEquals(SetupStep.PASSWORD, state.step)
        assertRefused(0, "Use at least 8 characters for the app password.")
        type(0, MAIN, MAIN)
        next()
        next()
        assertRefused(2, "Use at least 8 characters for the decoy password.")
        type(2, DECOY, DECOY)
        next()
        assertSetUp(listOf(MAIN, DECOY), others = emptyList())
    }

    @Test
    fun `leaving the app while setup runs saves nothing, and ends on the app password`() {
        toExtra()
        t.prompt.answers += CredentialPrompt.Result.CANCELLED
        t.prompt.during = {
            leave()
            assertTrue(state.isProcessing)
            // Neither goes anywhere while it runs
            time += 2_000
            model.setupNext { error("nothing is taken from the fields") }
            model.setupBack()
        }
        next()
        assertEquals(SetupStep.PASSWORD, state.step)
        assertEquals(
            SetupError("The screen lock was cancelled, so nothing was saved. Tap Set up to try again."), state.error
        )
        assertFalse(t.file.exists())
        assertEquals(emptyList<AuthEvent>(), events)
    }

    @Test
    fun `an app password that is wrong at the end is said on its own page`() {
        toExtra()
        type(0, "", "")
        next()
        assertEquals(SetupStep.PASSWORD, state.step)
        assertRefused(0, "Use at least 8 characters for the app password.")
    }

    @Test
    fun `back from the app password starts over, with the extra passwords off`() {
        toExtra()
        model.setUseDecoy(true)
        model.setUseDuress(true)
        type(2, DECOY, DECOY, DURESS, DURESS)
        back()
        back()
        assertEquals(SetupUiState(), state)

        toExtra()
        next()
        assertSetUp(listOf(MAIN), others = listOf(DECOY, DURESS))
    }
}
