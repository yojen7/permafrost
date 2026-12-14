package com.gorunjinian.metrovault.storage

import com.gorunjinian.metrovault.core.storage.ChangeResult
import com.gorunjinian.metrovault.core.storage.Sessions
import com.gorunjinian.metrovault.core.storage.StoredWallet
import com.gorunjinian.metrovault.core.storage.VaultSession
import com.gorunjinian.metrovault.data.model.WalletMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An unlock spends seconds in PBKDF2 and the credential prompt, and the app can be locked meanwhile:
 * every pause locks it. The session the unlock then opens must not outlive that lock.
 */
class SessionsTest {
    private class Recorder : VaultSession {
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

    private val sessions = Sessions()

    @Test
    fun `a session derived across a lock does not open, and is closed`() {
        val generation = sessions.generation() // the unlock starts
        sessions.close() // the app is locked meanwhile
        val s = Recorder()
        assertFalse(sessions.open(s, generation))
        assertTrue(s.closed)
        assertNull(sessions.current())
        assertFalse(sessions.isActive.value)
    }

    @Test
    fun `a session with no lock during its unlock opens`() {
        val s = Recorder()
        assertTrue(sessions.open(s, sessions.generation()))
        assertSame(s, sessions.current())
        assertTrue(sessions.isActive.value)
    }

    @Test
    fun `a refused late open leaves a session opened since untouched`() {
        val late = sessions.generation()
        sessions.close()
        val since = Recorder()
        assertTrue(sessions.open(since, sessions.generation()))
        assertFalse(sessions.open(Recorder(), late))
        assertSame(since, sessions.current())
        assertFalse(since.closed)
    }

    @Test
    fun `a session replaced by another is closed and the listeners are told`() {
        val first = Recorder()
        assertTrue(sessions.open(first, sessions.generation()))
        var told = 0
        sessions.onClose { told++ }
        val second = Recorder()
        assertTrue(sessions.open(second, sessions.generation()))
        assertTrue(first.closed)
        assertFalse(second.closed)
        assertSame(second, sessions.current())
        assertEquals("what the first left in memory goes", 1, told)
        // The same session opened again replaces nothing
        assertTrue(sessions.open(second, sessions.generation()))
        assertEquals(1, told)
    }

    @Test
    fun `a lock closes the session, moves the generation and tells the listeners`() {
        val s = Recorder()
        sessions.open(s, sessions.generation())
        var told = 0
        sessions.onClose { told++ }
        val before = sessions.generation()
        sessions.close()
        assertTrue(s.closed)
        assertEquals(before + 1, sessions.generation())
        assertNull(sessions.current())
        assertFalse(sessions.isActive.value)
        assertEquals(1, told)
    }
}
