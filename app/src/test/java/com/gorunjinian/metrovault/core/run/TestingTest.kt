package com.gorunjinian.metrovault.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections
import kotlin.concurrent.thread

/** The test support itself: what the ported tests will rely on in place of kotlinx's runBlocking and Unconfined. */
class TestingTest {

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
}
