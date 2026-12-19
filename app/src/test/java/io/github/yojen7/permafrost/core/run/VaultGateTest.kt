package io.github.yojen7.permafrost.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random

/** [VaultGate] against kotlinx's Mutex as Vault used it (the coroutines design's tests U1 to U6). */
class VaultGateTest {

    @get:Rule
    val crashes = CrashRule()

    private val gate = VaultGate()
    private val loop = TestLoop()
    private val failures = Collections.synchronizedList(ArrayList<Throwable>())
    private val scope = Scope(loop) { failures += it }
    private val order = Collections.synchronizedList(ArrayList<String>())

    private fun enter(name: String) = scope.launch { gate.withLock { order += name } }

    private fun assertFree() {
        assertTrue("the gate is free", gate.tryLock())
        gate.unlock()
    }

    @Test
    fun `a dispatcher refusing the gate handoff passes ownership to the next waiter`() {
        assertTrue(gate.tryLock())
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
    fun `U1 waiters get the gate in the order they came`() {
        val hold = OneShot<Unit>()
        scope.launch { gate.withLock { order += "A"; hold.await() } }
        enter("B")
        enter("C")
        enter("D")
        loop.runUntilIdle()
        assertEquals(listOf("A"), order)
        assertEquals(3, gate.waiting)
        hold.complete(Unit)
        loop.runUntilIdle()
        assertEquals(listOf("A", "B", "C", "D"), order)
        assertFree()
    }

    @Test
    fun `U2 unlock hands the gate to the next waiter, so tryLock can't take it in between`() {
        // Vault.status() cleans up only with tryLock: it must not slip in ahead of an unlock that waits
        assertTrue(gate.tryLock())
        enter("B")
        loop.runUntilIdle()
        gate.unlock()
        assertFalse(gate.tryLock())
        loop.runUntilIdle()
        assertEquals(listOf("B"), order)
        assertFree()
    }

    @Test
    fun `U3 a waiter cancelled while it waits is skipped`() {
        assertTrue(gate.tryLock())
        val b = enter("B")
        enter("C")
        loop.runUntilIdle()
        b.cancel()
        assertEquals("it left the queue", 1, gate.waiting)
        gate.unlock()
        loop.runUntilIdle()
        assertEquals(listOf("C"), order)
        assertFree()
    }

    @Test
    fun `U4 a waiter handed the gate but cancelled before it ran passes it on`() {
        assertTrue(gate.tryLock())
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
    fun `U5 a cancel racing the hand-off never leaves the gate held`() {
        val pool = Scope(Dispatch.background) { failures += it }
        val barrier = CyclicBarrier(2)
        repeat(10_000) { round ->
            assertTrue(gate.tryLock())
            val waiter = pool.launch { gate.withLock { } }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (gate.waiting == 0 && waiter.isActive) {
                check(System.nanoTime() < deadline) { "round $round: the waiter never queued" }
                Thread.yield()
            }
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
            assertTrue("round $round: the gate is free", gate.tryLock())
            gate.unlock()
        }
        assertTrue(failures.isEmpty())
    }

    @Test
    fun `U6 a coroutine that holds the gate, or a child of it, can't take it again`() {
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
    fun `U7 tryLock fails while the gate is held, by the caller's own coroutine too`() {
        // Vault.startOver holds the gate and calls status(), whose tryLock must then skip the cleanup
        var tried: Boolean? = null
        scope.launch { gate.withLock { tried = gate.tryLock() } }
        loop.runUntilIdle()
        assertEquals(false, tried)
        assertFree()
    }

    @Test
    fun `U8 a free gate is taken without a cancellation check, and a waiter's cancel never takes it`() {
        var held: Boolean? = null
        scope.launch {
            kotlin.coroutines.coroutineContext[Job]!!.cancel()
            gate.lock()
            held = !gate.tryLock()
            gate.unlock()
        }
        loop.runUntilIdle()
        assertEquals(true, held)

        assertTrue(gate.tryLock())
        val b = enter("B")
        loop.runUntilIdle()
        b.cancel()
        loop.runUntilIdle()
        gate.unlock()
        assertFree()
        assertTrue(order.isEmpty())
    }
}
