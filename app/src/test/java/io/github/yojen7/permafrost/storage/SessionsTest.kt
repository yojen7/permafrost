package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.storage.Sessions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * An unlock spends seconds in PBKDF2 and the credential prompt, and the app can be locked meanwhile:
 * every pause locks it. The session the unlock then opens must not outlive that lock.
 */
class SessionsTest {

    @get:Rule
    val crashes = CrashRule()

    private val sessions = Sessions()

    @Test
    fun `first delivers initial and changed values just like collect`() {
        val scope = Scope(TestLoop(immediate = true))
        val seen = mutableListOf<Boolean>()
        scope.launch {
            sessions.isActive.first {
                seen += it
                it
            }
        }
        sessions.close()
        sessions.close()
        sessions.open(FakeSession(), sessions.generation())
        assertEquals(listOf(false, true), seen)
        scope.cancel()
        sessions.close()
    }

    @Test
    fun `only an unconditional lock advances an empty session generation`() {
        var callbacks = 0
        sessions.onClose { callbacks++ }
        val stale = FakeSession()
        val initial = sessions.generation()
        sessions.close(stale)
        assertFalse(stale.open)
        assertEquals(initial, sessions.generation())
        assertEquals(0, callbacks)
        sessions.close()
        assertEquals(initial + 1, sessions.generation())
        assertEquals(1, callbacks)
        assertEquals(0L, sessions.ended.value)
    }

    @Test
    fun `a session derived across a lock does not open, and is closed`() {
        val generation = sessions.generation() // the unlock starts
        sessions.close() // the app is locked meanwhile
        val s = FakeSession()
        assertFalse(sessions.open(s, generation))
        assertFalse(s.open)
        assertNull(sessions.current())
        assertFalse(sessions.isActive.value)
    }

    @Test
    fun `a session with no lock during its unlock opens`() {
        val s = FakeSession()
        assertTrue(sessions.open(s, sessions.generation()))
        assertSame(s, sessions.current())
        assertTrue(sessions.isActive.value)
    }

    @Test
    fun `a refused late open leaves a session opened since untouched`() {
        val late = sessions.generation()
        sessions.close()
        val since = FakeSession()
        assertTrue(sessions.open(since, sessions.generation()))
        assertFalse(sessions.open(FakeSession(), late))
        assertSame(since, sessions.current())
        assertTrue(since.open)
    }

    @Test
    fun `a session replaced by another is closed and the listeners are told`() {
        val first = FakeSession()
        assertTrue(sessions.open(first, sessions.generation()))
        var told = 0
        sessions.onClose { told++ }
        val second = FakeSession()
        assertTrue(sessions.open(second, sessions.generation()))
        assertFalse(first.open)
        assertTrue(second.open)
        assertSame(second, sessions.current())
        assertEquals("what the first left in memory goes", 1, told)
        // The same session opened again replaces nothing
        assertTrue(sessions.open(second, sessions.generation()))
        assertEquals(1, told)
    }

    @Test
    fun `a lock closes the session, moves the generation and tells the listeners`() {
        val s = FakeSession()
        sessions.open(s, sessions.generation())
        var told = 0
        sessions.onClose { told++ }
        val before = sessions.generation()
        sessions.close()
        assertFalse(s.open)
        assertEquals(before + 1, sessions.generation())
        assertNull(sessions.current())
        assertFalse(sessions.isActive.value)
        assertEquals(1, told)
    }

    @Test
    fun `State collectors on an immediate dispatcher do not run under Sessions lock`() {
        val loop = TestLoop(immediate = true)
        val scope = Scope(loop)
        var activeChecks = 0
        var endedChecks = 0
        var initialized = false

        fun assertLockFree(context: String) {
            val read = CountDownLatch(1)
            thread(name = "sessions-lock-probe") {
                sessions.generation()
                sessions.current()
                read.countDown()
            }
            assertTrue("Sessions.lock held during $context", read.await(2, TimeUnit.SECONDS))
        }

        scope.launch {
            sessions.isActive.collect { active ->
                if (initialized) {
                    assertLockFree("isActive=$active")
                    activeChecks++
                }
            }
        }
        scope.launch {
            sessions.ended.collect { count ->
                if (initialized) {
                    assertLockFree("ended=$count")
                    endedChecks++
                }
            }
        }
        initialized = true

        assertTrue(sessions.open(FakeSession(), sessions.generation()))
        assertTrue(sessions.open(FakeSession(), sessions.generation()))
        sessions.close()
        scope.cancel()

        assertEquals(2, activeChecks) // true on first open, false on close
        assertEquals(2, endedChecks)  // 1 on replace, 2 on close
    }

    @Test
    fun `closing a specific session ends it when current and leaves a newer session untouched`() {
        val first = FakeSession()
        assertTrue(sessions.open(first, sessions.generation()))
        var told = 0
        sessions.onClose { told++ }
        val genBefore = sessions.generation()

        sessions.close(first)
        assertFalse(first.open)
        assertNull(sessions.current())
        assertFalse(sessions.isActive.value)
        assertEquals(genBefore + 1, sessions.generation())
        assertEquals(1, told)

        // Closing an older session after a newer one opened leaves the newer one open
        val newer = FakeSession()
        assertTrue(sessions.open(newer, sessions.generation()))
        val stale = FakeSession()
        sessions.close(stale)
        assertFalse(stale.open)
        assertSame(newer, sessions.current())
        assertTrue(newer.open)
        assertTrue(sessions.isActive.value)
        assertEquals(1, told)
    }

    @Test
    fun `a stale publish held after its snapshot is dropped after a newer close publishes`() {
        val openSnapshotted = CountDownLatch(1)
        val releaseOpen = CountDownLatch(1)
        var releaseTimedOut = false
        val racing = Sessions(beforePublish = { active ->
            if (active) {
                openSnapshotted.countDown()
                if (!releaseOpen.await(5, TimeUnit.SECONDS)) releaseTimedOut = true
            }
        })
        val loop = TestLoop(immediate = true)
        val scope = Scope(loop)
        val activeSeen = ArrayList<Boolean>()
        val endedSeen = ArrayList<Long>()
        scope.launch { racing.isActive.collect { activeSeen += it } }
        scope.launch { racing.ended.collect { endedSeen += it } }
        assertEquals(listOf(false), activeSeen)
        assertEquals(listOf(0L), endedSeen)

        val gen = racing.generation()
        var opened = false
        val opener = thread(name = "sessions-stale-open") {
            opened = racing.open(FakeSession(), gen)
        }
        assertTrue("opener took its snapshot", openSnapshotted.await(5, TimeUnit.SECONDS))

        // While the opener is paused after snapshotting active=true, a close publishes active=false, ended=1
        racing.close()
        assertFalse(racing.isActive.value)
        assertEquals(1L, racing.ended.value)

        // Release the stale publisher: its older snapshot must be dropped for isActive and ended together
        releaseOpen.countDown()
        opener.join(5_000)
        assertFalse("opener thread finished", opener.isAlive)
        assertFalse("opener latch did not time out", releaseTimedOut)
        assertTrue(opened)
        loop.runUntilIdle()

        assertFalse("stale active=true must not overwrite close", racing.isActive.value)
        assertEquals("ended must not move backwards", 1L, racing.ended.value)
        assertEquals("isActive collector must never see stale true", listOf(false), activeSeen)
        assertEquals("ended collector must stay monotonic", listOf(0L, 1L), endedSeen)
        scope.cancel()
    }
}
