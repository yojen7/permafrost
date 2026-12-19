package io.github.yojen7.permafrost.storage

import android.app.Activity
import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.storage.CredentialPrompt
import io.github.yojen7.permafrost.core.storage.SystemCredentialPrompt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

/**
 * Direct tests of [SystemCredentialPrompt]'s showing-prompt lifecycle (task 2 L2): a late callback
 * for a cancelled prompt must not clear a newer prompt's [detach] handler.
 */
class SystemCredentialPromptTest {

    @get:Rule
    val crashes = CrashRule()

    private lateinit var activity: Activity

    @Before
    fun setUp() {
        activity = Activity()
        SystemCredentialPrompt.attach(activity)
    }

    @After
    fun tearDown() {
        SystemCredentialPrompt.detach(activity)
    }

    @Test
    fun `detach cancels only the prompt started on that host even when attach overlaps`() {
        val main = TestLoop()
        val caller = TestLoop(immediate = true)
        val next = Activity()
        val cancelled = mutableListOf<Activity>()
        fun startPrompt() {
            Scope(caller).launch {
                SystemCredentialPrompt.confirmWith(main) { host, _ ->
                    { cancelled.add(host) }
                }
            }
            main.runUntilIdle()
            assertTrue(SystemCredentialPrompt.hasShowing)
        }
        try {
            startPrompt()
            SystemCredentialPrompt.attach(next)
            SystemCredentialPrompt.detach(activity)
            assertEquals(listOf(activity), cancelled)
            assertFalse(SystemCredentialPrompt.hasShowing)
            startPrompt()
            SystemCredentialPrompt.detach(activity)
            assertTrue(SystemCredentialPrompt.hasShowing)
            assertEquals(listOf(activity), cancelled)
            SystemCredentialPrompt.detach(next)
            assertEquals(listOf(activity, next), cancelled)
            assertFalse(SystemCredentialPrompt.hasShowing)
        } finally {
            SystemCredentialPrompt.detach(next)
            main.runUntilIdle()
            caller.runUntilIdle()
        }
    }

    @Test
    fun `a late callback for a job-cancelled prompt does not clobber a newer prompt's detach handler`() {
        val caller = TestLoop(immediate = true)
        val main = TestLoop()

        var endA: ((CredentialPrompt.Result) -> Unit)? = null
        var signalACancelled = 0
        var resultA: Any? = null
        val scopeA = Scope(caller)
        scopeA.launch {
            resultA = try {
                SystemCredentialPrompt.confirmWith(main) { _, end ->
                    endA = end
                    { signalACancelled++ }
                }
            } catch (e: CancellationException) {
                "cancelled"
            }
        }
        main.runUntilIdle()
        assertTrue(SystemCredentialPrompt.hasShowing)

        // Prompt A's job is cancelled before the system's error callback arrives
        scopeA.cancel()
        assertEquals(1, signalACancelled)
        assertFalse("cancel handler cleared A's endShowing", SystemCredentialPrompt.hasShowing)
        main.runUntilIdle()
        caller.runUntilIdle()
        assertEquals("cancelled", resultA)

        // Prompt B starts on the main thread
        var signalBCancelled = 0
        var resultB: CredentialPrompt.Result? = null
        val scopeB = Scope(caller)
        scopeB.launch {
            resultB = SystemCredentialPrompt.confirmWith(main) { _, _ ->
                { signalBCancelled++ }
            }
        }
        main.runUntilIdle()
        assertTrue(SystemCredentialPrompt.hasShowing)

        // Prompt A's late onAuthenticationError arrives after B is showing
        endA!!.invoke(CredentialPrompt.Result.CANCELLED)
        assertTrue("B's endShowing survived A's late callback", SystemCredentialPrompt.hasShowing)

        // onPause calls detach: B must be cancelled synchronously before detach returns
        SystemCredentialPrompt.detach(activity)
        assertEquals("B's signal cancelled synchronously in detach", 1, signalBCancelled)
        assertFalse(SystemCredentialPrompt.hasShowing)
        assertNull(resultB)
        main.runUntilIdle()
        caller.runUntilIdle()
        assertEquals(CredentialPrompt.Result.CANCELLED, resultB)
        scopeB.cancel()
        assertEquals(1, signalBCancelled)
    }

    @Test
    fun `confirmWith returns callback result, handles detached activity, and maps show exceptions to FAILED`() {
        val caller = TestLoop(immediate = true)
        val main = TestLoop()
        var answer: CredentialPrompt.Result? = null

        Scope(caller).launch {
            answer = SystemCredentialPrompt.confirmWith(main) { _, end ->
                end(CredentialPrompt.Result.CONFIRMED)
                val cancel: () -> Unit = {}
                cancel
            }
        }
        main.runUntilIdle()
        caller.runUntilIdle()
        assertEquals(CredentialPrompt.Result.CONFIRMED, answer)
        assertFalse(SystemCredentialPrompt.hasShowing)

        answer = null
        Scope(caller).launch {
            answer = SystemCredentialPrompt.confirmWith(main) { _, _ ->
                throw IllegalStateException("prompt unavailable")
            }
        }
        main.runUntilIdle()
        caller.runUntilIdle()
        assertEquals(CredentialPrompt.Result.FAILED, answer)
        assertFalse(SystemCredentialPrompt.hasShowing)

        SystemCredentialPrompt.detach(activity)
        answer = null
        Scope(caller).launch {
            answer = SystemCredentialPrompt.confirmWith(main) { _, _ -> error("must not show") }
        }
        main.runUntilIdle()
        caller.runUntilIdle()
        assertEquals(CredentialPrompt.Result.CANCELLED, answer)
    }
}
