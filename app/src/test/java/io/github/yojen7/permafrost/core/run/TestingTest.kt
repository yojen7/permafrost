package io.github.yojen7.permafrost.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The test support itself: what the ported tests will rely on in place of kotlinx's runBlocking and Unconfined. */
class TestingTest {

    @get:Rule
    val crashes = CrashRule()

    private val log = Collections.synchronizedList(ArrayList<String>())

    @Test
    fun `runBlocking returns once every coroutine launched in its scope has ended`() {
        // AuthViewModelTest passes runBlocking's scope to the view model and reads its state after
        val value = runBlocking {
            launch {
                val read = withContext(Dispatch.background) { "read on ${Thread.currentThread().name.take(6)}" }
                log += read
            }
            launch {
                delay(20)
                log += "after delay"
            }
            log += "block ends"
            1
        }
        assertEquals(1, value)
        assertEquals(setOf("block ends", "read on pf-bg-", "after delay"), log.toSet())
        assertEquals("block ends", log.first())
    }

    @Test
    fun `a child remains attached until cleanup on the real background pool finishes`() {
        val loop = TestLoop()
        val scope = Scope(loop)
        val cleaning = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cleaned = CountDownLatch(1)
        val child = scope.launch(Dispatch.background, onEnd = {
            cleaning.countDown()
            release.await(5, TimeUnit.SECONDS)
            cleaned.countDown()
        }) {}
        try {
            assertTrue(cleaning.await(5, TimeUnit.SECONDS))
            assertTrue(scope.job.hasChildren)
            assertFalse(child.isCompleted)
        } finally {
            release.countDown()
        }
        assertTrue(cleaned.await(5, TimeUnit.SECONDS))
        loop.runUntil { !scope.job.hasChildren }
        assertTrue(child.isCompleted)
        val secret = ByteArray(16) { 1 }
        runBlocking { launch(Dispatch.background, onEnd = { secret.fill(0) }) {} }
        assertTrue(secret.all { it == 0.toByte() })
    }

    @Test
    fun `runBlocking throws what a launched coroutine threw`() {
        val boom = IllegalStateException("boom")
        try {
            runBlocking {
                launch { throw boom }
                "done"
            }
            fail("no exception")
        } catch (e: IllegalStateException) {
            assertSame(boom, e)
        }
    }

    @Test
    fun `Unconfined runs a step at once, on the thread that resumes it`() {
        val shot = OneShot<Unit>()
        var resumedOn: Thread? = null
        Scope(Unconfined).launch {
            log += "started"
            shot.await()
            resumedOn = Thread.currentThread()
        }
        assertEquals(listOf("started"), log)
        val other = thread(name = "resumer") { shot.complete(Unit) }
        other.join()
        assertSame(other, resumedOn)
        assertTrue(log.size == 1)
    }

    @Test
    fun `CrashRule fails a test when a default-Scope coroutine crashes on a background thread`() {
        val boom = IllegalStateException("background crash")
        val nested = CrashRule()
        val stmt = nested.apply(object : Statement() {
            override fun evaluate() {
                val loop = TestLoop(immediate = true)
                val done = CountDownLatch(1)
                Scope(loop).launch {
                    withContext(Dispatch.background) {}
                    try {
                        throw boom
                    } finally {
                        done.countDown()
                    }
                }
                loop.runUntil { done.count == 0L }
                assertTrue(done.await(5, TimeUnit.SECONDS))
            }
        }, Description.EMPTY)
        try {
            stmt.evaluate()
            fail("expected CrashRule to fail the test")
        } catch (e: AssertionError) {
            assertSame(boom, e.cause)
        }
    }

    @Test
    fun `CrashRule fails a test on a direct crash call`() {
        val boom = RuntimeException("direct crash")
        val nested = CrashRule()
        val stmt = nested.apply(object : Statement() {
            override fun evaluate() {
                crash(boom)
            }
        }, Description.EMPTY)
        try {
            stmt.evaluate()
            fail("expected CrashRule to fail the test")
        } catch (e: AssertionError) {
            assertSame(boom, e.cause)
        }
    }

    @Test
    fun `TestLoop schedule clamps delays to MAX_DELAY_MS like Main and Pool`() {
        val loop = TestLoop()
        loop.advanceBy(100)
        var ran = false
        loop.schedule(Long.MAX_VALUE) { ran = true }

        loop.advanceBy(1)
        assertFalse("clamped delay must not overflow into the past", ran)
        loop.advanceBy(MAX_DELAY_MS - 2)
        assertFalse("clamped delay must not fire before MAX_DELAY_MS", ran)
        loop.advanceBy(1)
        assertTrue("clamped delay fires at MAX_DELAY_MS", ran)
    }

    @Test
    fun `runBlocking restores the previous onCrash hook instead of setting it to null`() {
        val outer = onCrash
        val seen = ArrayList<Throwable>()
        val sentinel: (Throwable) -> Unit = { seen += it }
        onCrash = sentinel
        try {
            assertEquals(42, runBlocking { 42 })
            assertSame("normal return restores previous hook", sentinel, onCrash)

            runCatching { runBlocking { throw IllegalStateException("fail") } }
            assertSame("throwing return restores previous hook", sentinel, onCrash)

            val later = RuntimeException("after runBlocking")
            crash(later)
            assertEquals(listOf(later), seen)
        } finally {
            onCrash = outer
        }
    }
}
