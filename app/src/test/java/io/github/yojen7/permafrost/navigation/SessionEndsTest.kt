package io.github.yojen7.permafrost.navigation

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.data.model.WalletMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.concurrent.thread

/**
 * What closes the session gate (MainActivity, [followSessionEnds]): every session that ends is
 * seen, however soon another opens after it. a port review: when the gate followed whether a
 * session was open, a close and an open on another thread before the main thread looked left it
 * open throughout, and the gate never ran for the session that ended.
 */
class SessionEndsTest {

    @get:Rule
    val crashes = CrashRule()
    private class Plain : VaultSession {
        var closed = false
        override val isOpen get() = !closed
        override fun metadata(): WalletMetadata? = null
        override fun entropy(): ByteArray? = null
        override fun hasWallet() = false
        override fun saveWallet(wallet: StoredWallet) = false
        override fun updateMetadata(metadata: WalletMetadata) = false
        override fun deleteWallet() = false
        override fun checkPassword(password: CharArray) = false
        override suspend fun changePassword(old: CharArray, new: CharArray) = ChangeResult.Failed
        override fun close() {
            closed = true
        }
    }

    private val main = TestLoop()
    private val sessions = Sessions()
    private var gateRuns = 0

    private fun follow() {
        followSessionEnds(Scope(main), main, sessions) { gateRuns++ }
    }

    @Test
    fun `a session that ends is seen even when another opens before the gate looks`() {
        follow()
        main.runUntilIdle()
        assertTrue(sessions.open(Plain(), sessions.generation()))
        main.runUntilIdle()
        val before = gateRuns

        // A lock and a new session on another thread (a wipe, then the duress session), both before
        // the main thread looks
        val first = sessions.current() as Plain
        thread {
            sessions.close()
            assertTrue(sessions.open(Plain(), sessions.generation()))
        }.join()
        assertTrue("a session is open again", sessions.isActive.value)
        main.runUntilIdle()

        assertTrue(first.closed)
        assertEquals("the gate ran for the session that ended", before + 1, gateRuns)
    }

    @Test
    fun `the gate runs once at the start, then once for each session that ends, never for one that opens`() {
        follow()
        assertEquals("posted, not run in the call", 0, gateRuns)
        main.runUntilIdle()
        assertEquals("once at the start", 1, gateRuns)

        sessions.close()
        main.runUntilIdle()
        assertEquals("no session was open: nothing ended", 1, gateRuns)

        sessions.open(Plain(), sessions.generation())
        main.runUntilIdle()
        assertEquals(1, gateRuns)

        // A session replaced by another ends too
        sessions.open(Plain(), sessions.generation())
        main.runUntilIdle()
        assertEquals(2, gateRuns)

        sessions.close()
        main.runUntilIdle()
        assertEquals(3, gateRuns)
    }
}
