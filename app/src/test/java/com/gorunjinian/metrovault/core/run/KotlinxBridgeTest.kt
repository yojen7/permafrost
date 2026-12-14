package com.gorunjinian.metrovault.core.run

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * While the app moves off kotlinx-coroutines (KotlinxBridge.kt, deleted with it): this runtime's
 * withContext, ensureActive and State called from kotlinx coroutines behave as kotlinx's own did.
 */
class KotlinxBridgeTest {

    /** A kotlinx dispatcher that queues, run when the test says. */
    private class Queue : CoroutineDispatcher() {
        val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun run() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    @Test
    fun `withContext from a kotlinx coroutine runs there and comes back, and a cancelled caller gets no value`() {
        val queue = Queue()
        val other = TestLoop()
        var got: Any? = null
        val job = CoroutineScope(queue).launch {
            got = withContext(other) { 42 }
        }
        queue.run()
        other.runUntilIdle()
        queue.run()
        assertEquals(42, got)

        got = null
        val cancelled = CoroutineScope(queue).launch {
            got = try {
                withContext(other) { 42 }
            } catch (e: CancellationException) {
                "cancelled"
            }
        }
        queue.run()
        other.runUntilIdle()
        // The value has arrived; the caller is cancelled before its resume runs
        assertEquals(1, queue.tasks.size)
        cancelled.cancel()
        queue.run()
        assertEquals("cancelled", got)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `withContext and ensureActive in a cancelled kotlinx coroutine throw before anything runs`() {
        val log = ArrayList<String>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch {
            scope.cancel()
            try {
                withContext(TestLoop()) { log += "block ran" }
            } catch (e: CancellationException) {
                log += "withContext threw"
            }
            try {
                ensureActive()
            } catch (e: CancellationException) {
                log += "ensureActive threw"
            }
        }
        assertEquals(listOf("withContext threw", "ensureActive threw"), log)
    }

    @Test
    fun `the vault gate waited on in kotlinx coroutines is first come first served, and a cancel never leaves it held`() {
        val queue = Queue()
        val gate = VaultGate()
        val order = ArrayList<String>()
        assertTrue(gate.tryLock())
        val b = CoroutineScope(queue).launch { gate.withLock { order += "B" } }
        val c = CoroutineScope(queue).launch { gate.withLock { order += "C" } }
        val d = CoroutineScope(queue).launch { gate.withLock { order += "D" } }
        queue.run()
        assertEquals(3, gate.waiting)
        // B leaves the queue when cancelled; C is handed the gate, and cancelled before it runs
        b.cancel()
        assertEquals(2, gate.waiting)
        gate.unlock()
        c.cancel()
        queue.run()
        assertEquals(listOf("D"), order)
        assertTrue(d.isCompleted)
        assertTrue("the gate is free", gate.tryLock())
        gate.unlock()
    }

    @Test
    fun `a wait in a kotlinx coroutine runs its cancel handler on the cancelling thread before cancel returns`() {
        val queue = Queue()
        val log = ArrayList<String>()
        var result: Any? = null
        val job = CoroutineScope(queue).launch {
            result = try {
                suspendCancellable<Int> { it.invokeOnCancellation { log += "handler" } }
            } catch (e: CancellationException) {
                "cancelled"
            }
        }
        queue.run()
        job.cancel()
        log += "cancel returned"
        assertEquals(listOf("handler", "cancel returned"), log)
        queue.run()
        assertEquals("cancelled", result)

        // And a OneShot's answer reaches a kotlinx waiter through its own dispatcher
        val shot = OneShot<Int>()
        var got: Int? = null
        CoroutineScope(queue).launch { got = shot.await() }
        queue.run()
        shot.complete(7)
        assertEquals("not in the call that answered", null, got)
        queue.run()
        assertEquals(7, got)
    }

    @Test
    fun `a State collected in a kotlinx coroutine gives the value now first, and leaves when the coroutine is cancelled`() {
        val queue = Queue()
        val state = State(0)
        val seen = ArrayList<Int>()
        val job = CoroutineScope(queue).launch { state.collect { seen += it } }
        queue.run()
        assertEquals(listOf(0), seen)
        state.value = 1
        state.value = 2
        queue.run()
        assertEquals(listOf(0, 2), seen)
        assertEquals(1, state.collectorCount)
        job.cancel()
        queue.run()
        assertEquals(0, state.collectorCount)
    }
}
