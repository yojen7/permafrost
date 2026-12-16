package io.github.yojen7.permafrost.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/** [OneShot], [LatestSlot] and [Work] (the coroutines design's tests O1 to O3). */
class SlotsTest {

    @get:Rule
    val crashes = CrashRule()

    private val log = Collections.synchronizedList(ArrayList<String>())

    @Test
    fun `O1 await ends with the cancellation, awaitNonCancellable waits for the answer and returns it`() {
        val loop = TestLoop()
        val shot = OneShot<String?>()
        var cancellable: Any? = "unset"
        var uncancellable: Any? = "unset"
        val a = Scope(loop).launch {
            cancellable = try {
                shot.await()
            } catch (e: CancellationException) {
                "cancelled"
            }
        }
        val b = Scope(loop).launch {
            uncancellable = shot.awaitNonCancellable()
            ensureActive()
            log += "not reached"
        }
        loop.runUntilIdle()
        a.cancel()
        b.cancel()
        loop.runUntilIdle()
        assertEquals("cancelled", cancellable)
        assertEquals("still waiting", "unset", uncancellable)
        assertTrue(shot.complete(null))
        assertFalse("only the first answer counts", shot.complete("late"))
        loop.runUntilIdle()
        assertNull(uncancellable)
        assertTrue(log.isEmpty())
    }

    @Test
    fun `O2 the slot keeps only the newest value, and close wakes a waiting take with null`() {
        val loop = TestLoop()
        val slot = LatestSlot<String>()
        slot.offer("frame 1")
        slot.offer("frame 2")
        val taken = ArrayList<String?>()
        Scope(loop).launch {
            while (true) {
                val frame = slot.take()
                taken += frame
                if (frame == null) break
            }
        }
        loop.runUntilIdle()
        assertEquals(listOf<String?>("frame 2"), taken)
        slot.offer("frame 3")
        loop.runUntilIdle()
        slot.close()
        slot.offer("after close")
        loop.runUntilIdle()
        assertEquals(listOf("frame 2", "frame 3", null), taken)
    }

    @Test
    fun `O3 join in a cancelled coroutine waits for the work to end, and the coroutine ends cancelled`() {
        // Vault.confirm: whatever ends the prompt, PBKDF2's output is zeroed only once PBKDF2 has ended
        val loop = TestLoop()
        val release = CountDownLatch(1)
        val output = ByteArray(32) { 1 }
        val failures = ArrayList<Throwable>()
        val work = Work.start {
            release.await(10, TimeUnit.SECONDS)
            log += "work ended"
            output
        }
        val never = OneShot<Unit>()
        val caller = Scope(loop) { failures += it }.launch {
            try {
                never.await()
            } catch (e: Throwable) {
                work.join()
                log += "joined"
                output.fill(0)
                throw e
            }
        }
        loop.runUntilIdle()
        caller.cancel()
        loop.runUntilIdle()
        Thread.sleep(100)
        loop.runUntilIdle()
        assertTrue("join waits", log.isEmpty())
        release.countDown()
        loop.runUntil { caller.isCompleted }
        assertEquals(listOf("work ended", "joined"), log)
        assertTrue(output.all { it == 0.toByte() })
        assertTrue("it ended by its cancellation", failures.isEmpty())
    }

    @Test
    fun `O3 await gives the work's value, or rethrows what it threw`() {
        val ok = Work.start { 7 }
        val bad = Work.start<Int> { throw ArithmeticException("x") }
        val got = runBlocking {
            val value = ok.await()
            val thrown = runCatching { bad.await() }.exceptionOrNull()
            value to thrown
        }
        assertEquals(7, got.first)
        assertTrue(got.second is ArithmeticException)
    }

    @Test
    fun `a rejected resume fails its waiter without stranding the next one`() {
        val shot = OneShot<Int>()
        val boom = IllegalStateException("queue closed")
        var reject = false
        val dispatcher = Main(immediate = false, post = {
            if (reject) throw boom
            it.run()
        })
        var failed: Throwable? = null
        var second: Int? = null
        val first = Scope(dispatcher).launch { failed = runCatching { shot.await() }.exceptionOrNull() }
        val loop = TestLoop()
        Scope(loop).launch { second = shot.await() }
        loop.runUntilIdle()
        reject = true
        assertTrue(shot.complete(42))
        loop.runUntilIdle()
        assertEquals(boom, failed)
        assertFalse(first.isActive)
        assertEquals(42, second)
    }

    @Test
    fun `O4 an error thrown while Work completes reaches crash and join does not hang`() {
        val boom = RuntimeException("dispatch rejected")
        val ready = CountDownLatch(1)
        val firstStep = ArrayDeque<Runnable>()
        var dispatches = 0
        val rejecting = object : Dispatcher() {
            override fun dispatch(task: Runnable) {
                if (++dispatches == 1) firstStep.addLast(task) else throw boom
            }

            override fun schedule(delayMs: Long, task: Runnable): Removable = error("unused")
        }
        val work = Work.start {
            ready.await(10, TimeUnit.SECONDS)
            42
        }
        Scope(rejecting).launch { work.await() }
        // Run the first step so the coroutine suspends as a waiter on work.end
        firstStep.removeFirst().run()
        ready.countDown()

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (crashes.crashes.isEmpty() && System.nanoTime() < deadline) Thread.sleep(10)
        val reported = crashes.drain()
        assertEquals(1, reported.size)
        assertEquals(boom, reported[0])
        // The result was stored before resuming waiters, so join completes without hanging
        runBlocking { work.join() }
    }

    @Test
    fun `a late registration captures its answer before a take can clear the slot`() {
        for (value in listOf(null, "answer")) {
            val shot = OneShot<String?>()
            shot.complete(value)
            val loop = TestLoop()
            lateinit var waiter: CancellableContinuation<String?>
            var captured: Result<String?>? = null
            var received: String? = "waiting"
            Scope(loop).launch {
                received = suspendCancellable {
                    waiter = it
                    captured = shot.registerOrRead(it)
                }
            }
            loop.runUntilIdle()
            assertEquals(value, runBlocking { shot.take() })
            assertFalse(shot.hasAnswer)
            waiter.resumeWith(checkNotNull(captured))
            loop.runUntilIdle()
            assertEquals(value, received)
        }
    }

    @Test
    fun `OneShot take returns the answer and clears it from the slot`() {
        val loop = TestLoop()
        val shot = OneShot<String>()
        var got: String? = null
        Scope(loop).launch { got = shot.take() }
        loop.runUntilIdle()
        assertTrue(shot.complete("secret"))
        assertTrue(shot.hasAnswer)
        loop.runUntilIdle()
        assertEquals("secret", got)
        assertFalse("answer is cleared once taken", shot.hasAnswer)

        // Already completed before take()
        val ready = OneShot<String>()
        ready.complete("already")
        assertTrue(ready.hasAnswer)
        assertEquals("already", runBlocking { ready.take() })
        assertFalse(ready.hasAnswer)

        // Cancelled while waiting: answer not kept even if completed before or after cancel
        val dropped = OneShot<String>()
        val waiter = Scope(loop).launch { dropped.take() }
        loop.runUntilIdle()
        dropped.complete("dropped")
        waiter.cancel()
        loop.runUntilIdle()
        assertFalse("answer cleared when taker is cancelled", dropped.hasAnswer)
    }
}
