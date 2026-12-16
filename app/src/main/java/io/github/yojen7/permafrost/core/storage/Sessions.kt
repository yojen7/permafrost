package io.github.yojen7.permafrost.core.storage

import io.github.yojen7.permafrost.core.run.ReadState
import io.github.yojen7.permafrost.core.run.State
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The open session, if any, and the lock generation.
 *
 * An unlock spends seconds in PBKDF2 and the credential prompt, and the app can be locked meanwhile
 * (every pause locks it). The unlock reads [generation] when the user acts and passes it to [open];
 * every [close] moves the generation on, so a session derived across a lock never opens.
 */
class Sessions internal constructor(
    private val beforePublish: ((active: Boolean) -> Unit)? = null,
) {
    constructor() : this(null)

    private data class Snapshot(val version: Long, val active: Boolean, val ended: Long)

    private val lock = Any()
    private var generation = 0L
    private var current: VaultSession? = null
    private var walletUsed = false
    private var endedCount = 0L
    private var version = 0L
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private val published = State(Snapshot(version = 0L, active = false, ended = 0L))

    val isActive: ReadState<Boolean> = project(published) { it.active }

    /**
     * How many sessions have ended: one more at every [close] of an open session, and for every
     * open session that [open] replaces. The session gate follows this, not [isActive]: a session
     * that ends and another that opens before the gate looks leave [isActive] true throughout.
     */
    val ended: ReadState<Long> = project(published) { it.ended }

    fun generation(): Long = synchronized(lock) { generation }

    /** The open session. Take it once per operation and use that reference throughout. */
    fun current(): VaultSession? = synchronized(lock) { current }

    /** Bind the return to Home to this session, even if signing unloads the wallet first. */
    internal fun markWalletUse(session: VaultSession): Boolean = synchronized(lock) {
        if (current !== session) return false
        walletUsed = true
        true
    }

    /** The first visit to Home after unlock must still allow the user to open a wallet. */
    internal fun closeAfterWalletUse(): Boolean {
        val used = synchronized(lock) { current.takeIf { walletUsed } } ?: return false
        close(used)
        return true
    }

    /**
     * Makes [session] the open one, unless the app was locked since [generation] was read: then
     * [session] is closed and false returned. A session it replaces ends as at a [close]: closed,
     * and the listeners told, so nothing of it stays in memory.
     */
    fun open(session: VaultSession, generation: Long): Boolean {
        var replaced: VaultSession? = null
        val snapshot = synchronized(lock) {
            if (generation != this.generation) {
                null
            } else {
                replaced = current
                if (current !== session) walletUsed = false
                current = session
                if (replaced != null && replaced !== session) endedCount++
                version++
                Snapshot(version, active = true, ended = endedCount)
            }
        }
        val opened = snapshot != null
        if (snapshot != null) publish(snapshot)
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
        val snapshot = synchronized(lock) {
            generation++
            closing = current
            current = null
            if (closing != null) endedCount++
            version++
            Snapshot(version, active = false, ended = endedCount)
        }
        publish(snapshot)
        closing?.close()
        listeners.forEach { it() }
    }

    /**
     * Closes [session], and ends it as the open session if it is still the current one (leaving any
     * newer session untouched).
     */
    fun close(session: VaultSession) {
        val snapshot = synchronized(lock) {
            if (current === session) {
                generation++
                current = null
                endedCount++
                version++
                Snapshot(version, active = false, ended = endedCount)
            } else {
                null
            }
        }
        if (snapshot != null) publish(snapshot)
        session.close()
        if (snapshot != null) listeners.forEach { it() }
    }

    /**
     * Publishes [snapshot] after releasing [lock] so collectors never run under [lock]. Any
     * snapshot older than the last published version is dropped for [isActive] and [ended] together.
     */
    private fun publish(snapshot: Snapshot) {
        beforePublish?.invoke(snapshot.active)
        published.update { current -> if (snapshot.version > current.version) snapshot else current }
    }

    private fun <T> project(source: ReadState<Snapshot>, select: (Snapshot) -> T): ReadState<T> =
        object : ReadState<T> {
            override val value: T get() = select(source.value)

            override suspend fun collect(action: suspend (T) -> Unit): Nothing {
                var hasLast = false
                var last: T? = null
                source.collect { snapshot ->
                    val next = select(snapshot)
                    if (!hasLast || last != next) {
                        hasLast = true
                        last = next
                        action(next)
                    }
                }
            }

            override suspend fun first(predicate: (T) -> Boolean): T {
                var hasLast = false
                var last: T? = null
                return select(source.first { snapshot ->
                    val next = select(snapshot)
                    if (!hasLast || last != next) {
                        hasLast = true
                        last = next
                        predicate(next)
                    } else {
                        false
                    }
                })
            }
        }

    /** Runs [listener] after every [close], on the closing thread. */
    fun onClose(listener: () -> Unit) {
        listeners += listener
    }
}
