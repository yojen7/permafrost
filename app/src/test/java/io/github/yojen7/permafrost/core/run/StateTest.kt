package io.github.yojen7.permafrost.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** [State] against kotlinx's StateFlow, as the app relies on it (the coroutines design's tests S1 to S6). */
class StateTest {

    @get:Rule
    val crashes = CrashRule()

    private data class Ui(val text: String)

    @Test
    fun `S1 a collector gets the value now first, before launch returns`() {
        // UnlockScreen applies its view model's state inline; the session gate runs once at start-up
        val state = State(false)
        val seen = ArrayList<Boolean>()
        Scope(TestLoop(immediate = true)).launch { state.collect { seen += it } }
        assertEquals(listOf(false), seen)
    }

    @Test
    fun `S2 a collector that wakes late gets only the newest value`() {
        val loop = TestLoop()
        val state = State(0)
        val seen = ArrayList<Int>()
        Scope(loop).launch { state.collect { seen += it } }
        loop.runUntilIdle()
        state.value = 1
        state.value = 2
        state.value = 3
        assertEquals("woken once", 1, loop.readyCount)
        loop.runUntilIdle()
        assertEquals(listOf(0, 3), seen)
    }

    @Test
    fun `S3 an equal value wakes no one, and each collector skips a value equal to its own last one`() {
        val first = TestLoop()
        val second = TestLoop()
        val state = State(Ui("a"))
        val a = ArrayList<Ui>()
        val b = ArrayList<Ui>()
        Scope(first).launch { state.collect { a += it } }
        Scope(second).launch { state.collect { b += it } }
        first.runUntilIdle()
        second.runUntilIdle()

        state.value = Ui("a")
        assertEquals("an equal value, a new instance, wakes no one", 0, first.readyCount + second.readyCount)
        assertFalse(state.compareAndSet(Ui("b"), Ui("c")))
        assertTrue(state.compareAndSet(Ui("a"), Ui("a")))
        assertEquals(0, first.readyCount + second.readyCount)

        state.value = Ui("b")
        first.runUntilIdle()
        state.value = Ui("a")
        first.runUntilIdle()
        // The second collector wakes only now, to the value it was last given
        second.runUntilIdle()
        assertEquals(listOf(Ui("a"), Ui("b"), Ui("a")), a)
        assertEquals(listOf(Ui("a")), b)
    }

    @Test
    fun `S4 a value written on another thread is collected on the collector's own thread`() {
        val loop = TestLoop(immediate = true)
        val state = State(0)
        val threads = Collections.synchronizedList(ArrayList<Thread>())
        Scope(loop).launch { state.collect { threads += Thread.currentThread() } }
        thread(name = "writer") { state.value = 1 }.join()
        assertEquals("not on the writer's thread", 1, threads.size)
        loop.runUntilIdle()
        assertEquals(listOf(Thread.currentThread(), Thread.currentThread()), threads)
    }

    @Test
    fun `S5 update from four threads loses no update`() {
        val state = State(0)
        val go = CountDownLatch(1)
        val writers = List(4) {
            thread {
                go.await()
                repeat(10_000) { state.update { it + 1 } }
            }
        }
        go.countDown()
        writers.forEach { it.join() }
        assertEquals(40_000, state.value)
    }

    @Test
    fun `S6 a cancelled collector leaves the state`() {
        val loop = TestLoop()
        val state = State(0)
        val job = Scope(loop).launch { state.collect { } }
        loop.runUntilIdle()
        assertEquals(1, state.collectorCount)
        job.cancel()
        loop.runUntilIdle()
        assertEquals(0, state.collectorCount)
        state.value = 1
        assertEquals(0, loop.readyCount)
    }

    @Test
    fun `S7 first and firstNotNull return the first value that matches, the value now included`() {
        val loop = TestLoop(immediate = true)
        val state = State<String?>(null)
        var found: String? = null
        Scope(loop).launch { found = state.firstNotNull() }
        assertNull(found)
        state.value = "preferences"
        assertEquals("preferences", found)
        assertEquals(0, state.collectorCount)

        var now: String? = null
        Scope(loop).launch { now = state.first { it != null } }
        assertEquals("without waiting", "preferences", now)
    }
}
