package io.github.yojen7.permafrost.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/**
 * The runtime's dispatch, cancellation, exceptions and delay (the coroutines design's tests R1 to R12),
 * each against the kotlinx 1.11.0 behaviour the app relies on.
 */
class RuntimeTest {

    @get:Rule
    val crashes = CrashRule()

    private val log = Collections.synchronizedList(ArrayList<String>())

    // ---- dispatch and launch -----------------------------------------------------------------

    @Test
    fun `R1 an immediate launch on its own thread runs the body before launch returns, a posted one after`() {
        Scope(TestLoop(immediate = true)).launch { log += "body" }
        log += "returned"
        assertEquals(listOf("body", "returned"), log)

        log.clear()
        val posted = TestLoop()
        Scope(posted).launch { log += "body" }
        log += "returned"
        posted.runUntilIdle()
        assertEquals(listOf("returned", "body"), log)
    }

    @Test
    fun `R1 a launch that switches to another dispatcher has suspended when launch returns`() {
        // LastWordScreen: work = scope.launch { withContext(Default) { ... }; work = null }
        val loop = TestLoop(immediate = true)
        val other = TestLoop()
        var work: Job? = null
        work = Scope(loop).launch {
            withContext(other) { log += "block" }
            work = null
        }
        assertNotNull(work)
        assertTrue(work!!.isActive)
        other.runUntilIdle()
        loop.runUntilIdle()
        assertNull(work)
        assertEquals(listOf("block"), log)
    }

    @Test
    fun `R2 steps resumed inside a running step wait their turn, in order, and outside any step they run in place`() {
        val scope = Scope(TestLoop(immediate = true))
        val a = OneShot<Unit>()
        scope.launch { a.await(); log += "a resumed" }
        // Outside any step: the waiter runs before complete returns
        a.complete(Unit)
        log += "a completed"
        assertEquals(listOf("a resumed", "a completed"), log)

        log.clear()
        val c = OneShot<Unit>()
        val d = OneShot<Unit>()
        scope.launch { c.await(); log += "c resumed" }
        scope.launch { d.await(); log += "d resumed" }
        // Inside a step: both wait until it has suspended or ended, then run in the order resumed
        scope.launch {
            log += "step starts"
            d.complete(Unit)
            c.complete(Unit)
            log += "step ends"
        }
        assertEquals(listOf("step starts", "step ends", "d resumed", "c resumed"), log)

        log.clear()
        // A launch inside a step waits the same way
        scope.launch {
            log += "outer"
            scope.launch { log += "inner" }
            log += "outer ends"
        }
        assertEquals(listOf("outer", "outer ends", "inner"), log)
    }

    @Test
    fun `R3 a cancelled job is inactive at once, and one that has ended too`() {
        val loop = TestLoop()
        val scope = Scope(loop)
        val job = scope.launch { log += "ran" }
        assertTrue(job.isActive)
        job.cancel()
        // Before its coroutine has run at all
        assertFalse(job.isActive)
        loop.runUntilIdle()
        assertTrue("a job cancelled before it starts never runs", log.isEmpty())

        val waiting = OneShot<Unit>()
        val suspended = scope.launch { waiting.await() }
        loop.runUntilIdle()
        assertTrue(suspended.isActive)
        suspended.cancel()
        assertFalse("inactive before the cancellation has reached the coroutine", suspended.isActive)
        assertEquals(1, loop.readyCount)

        val done = scope.launch { }
        loop.runUntilIdle()
        assertFalse(done.isActive)
        assertTrue(scope.job.isActive)
    }

    // ---- cancellation ------------------------------------------------------------------------

    @Test
    fun `R4 the cancel handler runs once, on the cancelling thread, before cancel returns, and a later resume is ignored`() {
        val loop = TestLoop()
        var cont: CancellableContinuation<Int>? = null
        var result: Any? = null
        val job = Scope(loop).launch {
            result = try {
                suspendCancellable<Int> { c ->
                    cont = c
                    c.invokeOnCancellation { log += "handler on ${Thread.currentThread().name}" }
                }
            } catch (e: CancellationException) {
                "cancelled"
            }
        }
        loop.runUntilIdle()

        val canceller = Thread({
            job.cancel()
            log += "cancel returned"
        }, "canceller")
        canceller.start()
        canceller.join()
        assertEquals(listOf("handler on canceller", "cancel returned"), log)
        assertTrue(cont!!.isCancelled)
        assertFalse(cont.isActive)

        cont.resume(7)
        loop.runUntilIdle()
        assertEquals("cancelled", result)
        assertEquals("the handler ran once", 2, log.size)
    }

    @Test
    fun `R5 a handler given to a continuation cancelled already runs at once`() {
        val loop = TestLoop()
        var ended: Throwable? = null
        Scope(loop).launch {
            try {
                coroutineContext[Job]!!.cancel()
                suspendCancellable<Unit> { c ->
                    c.invokeOnCancellation { log += "handler" }
                    log += "registered"
                }
            } catch (e: CancellationException) {
                ended = e
            }
        }
        loop.runUntilIdle()
        assertEquals(listOf("handler", "registered"), log)
        assertNotNull(ended)
    }

    @Test
    fun `R6 a value that arrives for a cancelled caller is not handed over (prompt cancellation)`() {
        val loop = TestLoop()
        val other = TestLoop()
        var got: Any? = null
        val job = Scope(loop).launch {
            got = try {
                withContext(other) { 42 }
            } catch (e: CancellationException) {
                "cancelled"
            }
        }
        loop.runUntilIdle()
        // The block runs and returns 42; the caller's resume is queued on its own loop
        other.runUntilIdle()
        assertEquals(1, loop.readyCount)
        // The caller is cancelled after the value arrived, before its resume runs
        job.cancel()
        loop.runUntilIdle()
        assertEquals("cancelled", got)

        // The same for a value given to a suspended coroutine
        val shot = OneShot<Int>()
        var taken: Any? = null
        val waiter = Scope(loop).launch {
            taken = try {
                shot.await()
            } catch (e: CancellationException) {
                "cancelled"
            }
        }
        loop.runUntilIdle()
        shot.complete(5)
        waiter.cancel()
        loop.runUntilIdle()
        assertEquals("cancelled", taken)
    }

    @Test
    fun `R6 a caller cancelled while its block runs waits for the block to end, then gets the cancellation`() {
        // Vault.changePassword holds the gate across withContext(Default) { checkPassword(old) }:
        // a cancel must not let it go while the check still runs
        val loop = TestLoop()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        var got: Any? = null
        val job = Scope(loop).launch {
            got = try {
                withContext(Dispatch.background) {
                    started.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    log += "block ended"
                    42
                }
            } catch (e: CancellationException) {
                log += "caller resumed"
                "cancelled"
            }
        }
        loop.runUntilIdle()
        assertTrue(started.await(10, TimeUnit.SECONDS))
        job.cancel()
        // Time enough for a caller that does not wait to be resumed
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(300)
        while (System.nanoTime() < until) {
            loop.runUntilIdle()
            Thread.sleep(10)
        }
        assertTrue("the caller waits for the block", log.isEmpty())
        release.countDown()
        loop.runUntil { got != null }
        assertEquals(listOf("block ended", "caller resumed"), log)
        assertEquals("cancelled", got)
    }

    @Test
    fun `fast context return observes caller cancellation after the child ends`() {
        val loop = TestLoop()
        val scope = Scope(loop)
        val inline = Main(immediate = false, post = { step ->
            step.run()
            scope.cancel()
        })
        scope.launch {
            try {
                withContext(inline) { log += "child" }
                log += "late value"
            } catch (e: CancellationException) {
                log += "cancelled"
            }
        }
        loop.runUntilIdle()
        assertEquals(listOf("child", "cancelled"), log)
    }

    @Test
    fun `R7 withContext in a cancelled caller throws before the block runs, on another dispatcher or its own`() {
        val loop = TestLoop()
        val other = TestLoop()
        for (target in listOf(other, loop)) {
            log.clear()
            Scope(loop).launch {
                coroutineContext[Job]!!.cancel()
                try {
                    withContext(target) { log += "block ran" }
                } catch (e: CancellationException) {
                    log += "threw"
                }
            }
            loop.runUntilIdle()
            other.runUntilIdle()
            loop.runUntilIdle()
            assertEquals(listOf("threw"), log)
        }
    }

    @Test
    fun `R8 cancelling a scope cancels every coroutine in it, nested ones too, and starts nothing after`() {
        for (immediate in listOf(false, true)) {
            log.clear()
            val loop = TestLoop(immediate)
            val other = TestLoop()
            val scope = Scope(loop)
            scope.launch {
                withContext(other) { suspendCancellable<Unit> { it.invokeOnCancellation { log += "nested handler" } } }
            }
            scope.launch { suspendCancellable<Unit> { it.invokeOnCancellation { log += "sibling handler" } } }
            loop.runUntilIdle()
            other.runUntilIdle()

            scope.cancel()
            log += "cancel returned"
            assertEquals(listOf("nested handler", "sibling handler", "cancel returned"), log)

            val late = scope.launch { log += "late body" }
            assertFalse(late.isActive)
            loop.runUntilIdle()
            other.runUntilIdle()
            loop.runUntilIdle()
            assertFalse(log.contains("late body"))
            assertFalse(scope.job.hasChildren)
        }
    }

    // ---- exceptions --------------------------------------------------------------------------

    @Test
    fun `R9 a failing coroutine reaches the failure handler once, and its siblings and scope go on`() {
        val loop = TestLoop()
        val failures = ArrayList<Throwable>()
        val scope = Scope(loop) { failures += it }
        val boom = IllegalStateException("boom")
        val shot = OneShot<Unit>()
        val sibling = scope.launch { shot.await(); log += "sibling" }
        scope.launch { throw boom }
        loop.runUntilIdle()

        assertEquals(1, failures.size)
        assertSame(boom, failures[0])
        assertTrue(scope.job.isActive)
        assertTrue(sibling.isActive)
        shot.complete(Unit)
        scope.launch { log += "later" }
        loop.runUntilIdle()
        assertEquals(listOf("sibling", "later"), log)
    }

    @Test
    fun `R10 a cancellation from a coroutine is not reported, and withContext rethrows the block's own exception`() {
        val loop = TestLoop()
        val other = TestLoop()
        val failures = ArrayList<Throwable>()
        val scope = Scope(loop) { failures += it }
        scope.launch { throw CancellationException("its own") }
        val disk = IOException("disk")
        var got: Throwable? = null
        scope.launch {
            try {
                withContext(other) { throw disk }
            } catch (e: Throwable) {
                got = e
            }
        }
        loop.runUntilIdle()
        other.runUntilIdle()
        loop.runUntilIdle()
        assertTrue(failures.isEmpty())
        assertSame(disk, got)

        // An exception beats the cancellation: a caller cancelled meanwhile still gets it
        got = null
        val job = scope.launch {
            try {
                withContext(other) { throw disk }
            } catch (e: Throwable) {
                got = e
            }
        }
        loop.runUntilIdle()
        other.runUntilIdle()
        job.cancel()
        loop.runUntilIdle()
        assertSame(disk, got)
    }

    @Test
    fun `R11 the cancellation is a java util concurrent CancellationException`() {
        val loop = TestLoop()
        var caught: Throwable? = null
        val job = Scope(loop).launch {
            try {
                suspendCancellable<Unit> { }
            } catch (e: Throwable) {
                caught = e
            }
        }
        loop.runUntilIdle()
        job.cancel()
        loop.runUntilIdle()
        assertTrue(caught is java.util.concurrent.CancellationException)
    }

    // ---- delay -------------------------------------------------------------------------------

    @Test
    fun `R12 delay resumes when its time comes, and a cancel takes its timer back at once`() {
        val loop = TestLoop()
        val scope = Scope(loop)
        scope.launch {
            delay(100)
            log += "woke at ${loop.now}"
        }
        loop.advanceBy(99)
        assertTrue(log.isEmpty())
        loop.advanceBy(1)
        assertEquals(listOf("woke at 100"), log)

        log.clear()
        val loop2 = TestLoop()
        val job = Scope(loop2).launch {
            try {
                delay(100)
            } catch (e: CancellationException) {
                log += "cancelled at ${loop2.now}"
            }
        }
        loop2.advanceBy(50)
        assertEquals(1, loop2.timerCount)
        job.cancel()
        assertEquals("the timer is gone", 0, loop2.timerCount)
        loop2.runUntilIdle()
        assertEquals(listOf("cancelled at 50"), log)
        loop2.advanceBy(100)
        assertEquals(1, log.size)

        // No time at all: no suspension, as kotlinx's
        log.clear()
        Scope(TestLoop(immediate = true)).launch {
            delay(0)
            log += "after delay 0"
        }
        assertEquals(listOf("after delay 0"), log)
    }

    @Test
    fun `R13 delay on a dispatcher without a clock of its own goes by the background pool's`() {
        val woke = CountDownLatch(1)
        var thread: String? = null
        val started = System.nanoTime()
        Scope(Unconfined).launch {
            delay(50)
            thread = Thread.currentThread().name
            woke.countDown()
        }
        assertTrue(woke.await(10, TimeUnit.SECONDS))
        assertTrue(System.nanoTime() - started >= TimeUnit.MILLISECONDS.toNanos(50))
        assertTrue(thread!!.startsWith("pf-bg-"))
    }

    // ---- the credential prompt's shape -------------------------------------------------------

    @Test
    fun `a prompt cancelled with its screen cancels its signal before the cancel returns`() {
        // SystemCredentialPrompt.confirm: withContext(main) { suspendCancellable { cont.invokeOnCancellation
        // { signal.cancel() } } }, cancelled when onPause takes the screen down and its scope with it
        val loop = TestLoop(immediate = true)
        val main = TestLoop()
        val scope = Scope(loop)
        var answer: Any? = null
        scope.launch {
            answer = try {
                withContext(main) {
                    suspendCancellable<String> { cont -> cont.invokeOnCancellation { log += "signal cancelled" } }
                }
            } catch (e: CancellationException) {
                "cancelled"
            }
        }
        main.runUntilIdle()
        scope.cancel()
        log += "onPause returns"
        assertEquals(listOf("signal cancelled", "onPause returns"), log)
        main.runUntilIdle()
        loop.runUntilIdle()
        assertEquals("cancelled", answer)
    }

    @Test
    fun `a prompt ended by detach answers through a posted step, and a later cancel finds nothing to cancel`() {
        // SystemCredentialPrompt.detach: signal.cancel(), then end(CANCELLED) resumes the continuation
        val loop = TestLoop(immediate = true)
        val main = TestLoop()
        var cont: CancellableContinuation<String>? = null
        var answer: String? = null
        val job = Scope(loop).launch {
            answer = withContext(main) {
                suspendCancellable<String> { c ->
                    cont = c
                    c.invokeOnCancellation { log += "signal cancelled by the job" }
                }
            }
        }
        main.runUntilIdle()
        if (cont!!.isActive) cont.resume("CANCELLED")
        assertNull("not inside the call that ended the prompt", answer)
        main.runUntilIdle()
        loop.runUntilIdle()
        assertEquals("CANCELLED", answer)
        job.cancel()
        assertTrue(log.isEmpty())
    }

    // ---- trampoline cleanup and Main dispatcher (task 2 gaps 2 and 3) ------------------------

    @Test
    fun `R2b a throw inside Trampoline removes the thread queue so the next step still runs`() {
        val boom = IllegalStateException("trampoline throw")
        val thrown = runCatching { Trampoline.run { throw boom } }.exceptionOrNull()
        assertSame(boom, thrown)
        var ran = false
        Trampoline.run { ran = true }
        assertTrue("the trampoline queue was dropped after the throw", ran)
    }

    @Test
    fun `Main exercises immediate vs posted dispatch, trampoline ordering, MAX_DELAY_MS cap and removeCallbacks`() {
        val mainThread = Thread.currentThread()
        val posted = ArrayDeque<Runnable>()
        val scheduled = ArrayList<Pair<Runnable, Long>>()
        val removed = ArrayList<Runnable>()
        fun makeMain(immediate: Boolean) = Main(
            immediate = immediate,
            onMainThread = { Thread.currentThread() === mainThread },
            post = { posted.addLast(it) },
            postDelayed = { r, ms -> scheduled += r to ms },
            remove = { removed += it },
        )

        val immediate = makeMain(immediate = true)
        val nonImmediate = makeMain(immediate = false)

        // On main thread: immediate needs no dispatch, non-immediate always does
        assertFalse(immediate.isDispatchNeeded())
        assertTrue(nonImmediate.isDispatchNeeded())

        // Off main thread: even immediate needs dispatch
        var offThreadImmediate: Boolean? = null
        thread(name = "other") { offThreadImmediate = immediate.isDispatchNeeded() }.join()
        assertEquals(true, offThreadImmediate)

        // R1 and R2 on Main
        Scope(immediate).launch {
            log += "outer"
            Scope(immediate).launch { log += "inner" }
            log += "outer ends"
        }
        assertEquals(listOf("outer", "outer ends", "inner"), log)
        assertTrue(posted.isEmpty())

        log.clear()
        Scope(nonImmediate).launch { log += "posted body" }
        log += "returned"
        assertEquals(listOf("returned"), log)
        while (posted.isNotEmpty()) posted.removeFirst().run()
        assertEquals(listOf("returned", "posted body"), log)

        // R12: delay caps at MAX_DELAY_MS and cancellation calls removeCallbacks with the same Runnable
        val scope = Scope(immediate)
        val delayed = scope.launch { delay(Long.MAX_VALUE) }
        assertEquals(1, scheduled.size)
        assertEquals(MAX_DELAY_MS, scheduled[0].second)
        delayed.cancel()
        assertEquals(1, removed.size)
        assertSame(scheduled[0].first, removed[0])
    }

    @Test
    fun `L1 a throwing cancel handler still cancels its coroutine and siblings and reports the first error`() {
        val loop = TestLoop()
        val other = TestLoop()
        val scope = Scope(loop)
        val boom1 = IllegalStateException("handler 1")
        val boom2 = IllegalStateException("handler 2")
        var child1Cancelled = false
        var child2Cancelled = false
        var siblingCancelled = false

        scope.launch {
            try {
                suspendCancellable<Unit> { it.invokeOnCancellation { throw boom1 } }
            } catch (e: CancellationException) {
                child1Cancelled = true
            } finally {
                log += "child1 finally"
            }
        }
        scope.launch {
            try {
                withContext(other) {
                    suspendCancellable<Unit> { it.invokeOnCancellation { throw boom2 } }
                }
            } catch (e: CancellationException) {
                child2Cancelled = true
            } finally {
                log += "child2 finally"
            }
        }
        scope.launch {
            try {
                suspendCancellable<Unit> { it.invokeOnCancellation { log += "sibling handler" } }
            } catch (e: CancellationException) {
                siblingCancelled = true
            } finally {
                log += "sibling finally"
            }
        }
        loop.runUntilIdle()
        other.runUntilIdle()

        scope.cancel()
        log += "cancel returned"

        assertEquals(listOf("sibling handler", "cancel returned"), log)
        val reported = crashes.drain()
        assertEquals(1, reported.size)
        assertSame(boom1, reported[0])

        loop.runUntilIdle()
        other.runUntilIdle()
        loop.runUntilIdle()

        assertTrue(child1Cancelled)
        assertTrue(child2Cancelled)
        assertTrue(siblingCancelled)
        assertTrue(log.contains("child1 finally"))
        assertTrue(log.contains("child2 finally"))
        assertTrue(log.contains("sibling finally"))
    }

    @Test
    fun `launch onEnd runs once on normal completion, exception, already-cancelled scope, and queued cancellation`() {
        val loop = TestLoop(immediate = true)
        val failures = ArrayList<Throwable>()
        val scope = Scope(loop) { failures += it }

        // Normal completion
        var normalEnds = 0
        scope.launch(onEnd = { normalEnds++ }) { log += "normal" }
        assertEquals(1, normalEnds)

        // Uncaught exception
        var failEnds = 0
        scope.launch(onEnd = { failEnds++ }) { throw IllegalStateException("boom") }
        assertEquals(1, failEnds)
        assertEquals(1, failures.size)

        // Queued inside a running step, left active
        var queuedActiveEnds = 0
        var sawActive = false
        scope.launch {
            scope.launch(onEnd = { queuedActiveEnds++ }) { sawActive = true }
            assertEquals("not ended before queued step runs", 0, queuedActiveEnds)
        }
        assertTrue(sawActive)
        assertEquals(1, queuedActiveEnds)

        // Queued inside a running step, cancelled before the queued step starts
        var queuedCancelledEnds = 0
        var queuedCancelledRan = false
        scope.launch {
            scope.launch(onEnd = { queuedCancelledEnds++ }) { queuedCancelledRan = true }
            scope.cancel()
        }
        assertFalse("block never ran", queuedCancelledRan)
        assertEquals("onEnd still ran once", 1, queuedCancelledEnds)

        // Already-cancelled scope
        var lateEnds = 0
        var lateRan = false
        scope.launch(onEnd = { lateEnds++ }) { lateRan = true }
        assertFalse(lateRan)
        assertEquals(1, lateEnds)
    }
}
