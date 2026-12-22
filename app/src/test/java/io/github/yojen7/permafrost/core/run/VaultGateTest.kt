package io.github.yojen7.permafrost.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random

/** [VaultGate] against kotlinx's Mutex as Vault used it. */
class VaultGateTest {

    @get:Rule
    val crashes = CrashRule()

    private val gate = VaultGate()
    private val loop = TestLoop()
    private val failures = Collections.synchronizedList(ArrayList<Throwable>())
    private val scope = Scope(loop) { failures += it }
    private val order = Collections.synchronizedList(ArrayList<String>())

    private fun enter(name: String) = scope.launch { gate.withLock { order += name } }

    /** Takes the free gate and leaves it held: the test gives it back with unlock. */
    private fun hold() {
        var held = false
        scope.launch { gate.lock(); held = true }
        loop.runUntilIdle()
        assertTrue("the gate was free", held)
    }

    private fun assertFree() {
        hold()
        gate.unlock()
    }

    @Test
    fun `a dispatcher refusing the gate handoff passes ownership to the next waiter`() {
        hold()
        var reject = false
        val refused = Main(immediate = false, post = { if (reject) error("closed") else it.run() })
        scope.launch(refused) { gate.withLock { order += "A" } }
        enter("B")
        loop.runUntilIdle()
        reject = true
        gate.unlock()
        loop.runUntilIdle()
        assertEquals(listOf("B"), order)
        assertEquals("closed", failures.single().message)
        assertFree()
    }

    @Test
    fun `waiters get the gate in the order they came`() {
        val hold = OneShot<Unit>()
        scope.launch { gate.withLock { order += "A"; hold.await() } }
        enter("B")
        enter("C")
        enter("D")
        loop.runUntilIdle()
        assertEquals(listOf("A"), order)
        hold.complete(Unit)
        loop.runUntilIdle()
        assertEquals(listOf("A", "B", "C", "D"), order)
        assertFree()
    }

    @Test
    fun `unlock hands the gate to the next waiter, so a lock in between can't take it`() {
        val other = TestLoop()
        hold()
        enter("B")
        loop.runUntilIdle()
        gate.unlock()
        // The gate is B's, which has not run yet
        scope.launch(other) { gate.withLock { order += "C" } }
        other.runUntilIdle()
        assertTrue(order.isEmpty())
        loop.runUntilIdle()
        other.runUntilIdle()
        assertEquals(listOf("B", "C"), order)
        assertFree()
    }

    @Test
    fun `a waiter cancelled while it waits is skipped`() {
        hold()
        val b = enter("B")
        enter("C")
        loop.runUntilIdle()
        b.cancel()
        gate.unlock()
        loop.runUntilIdle()
        assertEquals(listOf("C"), order)
        assertFree()
    }

    @Test
    fun `a waiter handed the gate but cancelled before it ran passes it on`() {
        hold()
        val b = enter("B")
        enter("C")
        loop.runUntilIdle()
        // B is handed the gate; its resume waits on the loop, and B is cancelled first
        gate.unlock()
        b.cancel()
        loop.runUntilIdle()
        assertEquals(listOf("C"), order)
        assertFree()
        assertTrue(failures.isEmpty())
    }

    @Test
    fun `a cancel racing the hand-off never leaves the gate held`() {
        val pool = Scope(Dispatch.background) { failures += it }
        val barrier = CyclicBarrier(2)
        // The waiter's first step runs inside launch, so that it waits by then; the next on the pool
        var waiting = false
        val start = Main(immediate = false, post = { if (waiting) Dispatch.background.dispatch(it) else it.run() })
        repeat(10_000) { round ->
            hold()
            waiting = false
            val waiter = pool.launch(start) { gate.withLock { } }
            waiting = true
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            val spin = Random.nextInt(50)
            val unlocker = thread {
                barrier.await()
                repeat(spin) { Thread.yield() }
                gate.unlock()
            }
            barrier.await()
            repeat(50 - spin) { Thread.yield() }
            waiter.cancel()
            unlocker.join()
            while (!waiter.isCompleted) {
                check(System.nanoTime() < deadline) { "round $round: the waiter never ended" }
                Thread.yield()
            }
            assertFree()
        }
        assertTrue(failures.isEmpty())
    }

    @Test
    fun `a coroutine that holds the gate, or a child of it, can't take it again`() {
        val other = TestLoop()
        scope.launch { gate.withLock { gate.withLock { order += "inner" } } }
        loop.runUntilIdle()
        scope.launch { gate.withLock { withContext(other) { gate.lock() } } }
        loop.runUntilIdle()
        other.runUntilIdle()
        loop.runUntilIdle()
        assertEquals(2, failures.size)
        assertTrue(failures.all { it is IllegalStateException && it.message == "vault gate re-entered" })
        assertTrue(order.isEmpty())
        assertFree()
    }

    @Test
    fun `a free gate is taken without a cancellation check, and a waiter's cancel never takes it`() {
        scope.launch {
            kotlin.coroutines.coroutineContext[Job]!!.cancel()
            gate.lock()
            order += "A"
        }
        val b = enter("B")
        loop.runUntilIdle()
        b.cancel()
        loop.runUntilIdle()
        gate.unlock()
        assertFree()
        assertEquals(listOf("A"), order)
    }
}
