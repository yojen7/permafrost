package com.gorunjinian.metrovault.core.storage

import com.gorunjinian.metrovault.core.run.ReadState
import com.gorunjinian.metrovault.core.run.State
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The open session, if any, and the lock generation.
 *
 * An unlock spends seconds in PBKDF2 and the credential prompt, and the app can be locked meanwhile
 * (every pause locks it). The unlock reads [generation] when the user acts and passes it to [open];
 * every [close] moves the generation on, so a session derived across a lock never opens.
 */
class Sessions {
    private val lock = Any()
    private var generation = 0L
    private var current: VaultSession? = null
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private val _isActive = State(false)
    val isActive: ReadState<Boolean> = _isActive

    private val _ended = State(0L)

    /**
     * How many sessions have ended: one more at every [close] of an open session, and for every
     * open session that [open] replaces. The session gate follows this, not [isActive]: a session
     * that ends and another that opens before the gate looks leave [isActive] true throughout.
     */
    val ended: ReadState<Long> = _ended

    fun generation(): Long = synchronized(lock) { generation }

    /** The open session. Take it once per operation and use that reference throughout. */
    fun current(): VaultSession? = synchronized(lock) { current }

    /**
     * Makes [session] the open one, unless the app was locked since [generation] was read: then
     * [session] is closed and false returned. A session it replaces ends as at a [close]: closed,
     * and the listeners told, so nothing of it stays in memory.
     */
    fun open(session: VaultSession, generation: Long): Boolean {
        var replaced: VaultSession? = null
        val opened = synchronized(lock) {
            if (generation != this.generation) {
                false
            } else {
                replaced = current
                current = session
                _isActive.value = true
                if (replaced != null && replaced !== session) _ended.update { it + 1 }
                true
            }
        }
        // Closed outside the lock: a session's close waits for a write in progress
        if (!opened) session.close()
        replaced?.takeIf { it !== session }?.let { old ->
            old.close()
            listeners.forEach { it() }
        }
        return opened
    }

    /** Locks: closes the open session (zeroing its keys) and moves the generation on. */
    fun close() {
        val closing: VaultSession?
        synchronized(lock) {
            generation++
            closing = current
            current = null
            _isActive.value = false
            if (closing != null) _ended.update { it + 1 }
        }
        closing?.close()
        listeners.forEach { it() }
    }

    /** Runs [listener] after every [close], on the closing thread. */
    fun onClose(listener: () -> Unit) {
        listeners += listener
    }
}
