package io.github.yojen7.permafrost.core.run

import kotlin.coroutines.coroutineContext

/**
 * The vault's gate: setup, unlock, start over and password changes, one at a time (kotlinx's Mutex,
 * as the vault used it).
 *
 * - First come, first served: [unlock] hands the gate straight to the first coroutine still waiting,
 *   so a [tryLock] in between can't take it.
 * - A waiter cancelled while it waits leaves the queue. One cancelled after the gate was handed to it,
 *   but before it ran, passes the gate on to the next.
 * - Not reentrant: a [lock] from a coroutine that holds the gate, or from a child of it (a
 *   withContext block), is an error, where kotlinx's would wait forever.
 * - [lock] on a free gate takes it without checking for cancellation, as kotlinx's does.
 */
internal class VaultGate {
    private val lock = Any()

    // Guarded by lock. Null while free; else the holder's job, or a token for a holder without one.
    // Waiters are queued only while the gate is held.
    private var owner: Any? = null
    private val waiters = ArrayDeque<Waiter>()

    private class Waiter(val cont: CancellableContinuation<Unit>, val owner: Any)

    /** Takes the gate if it is free and no one waits for it; never waits. False while anyone holds it, the caller too. */
    fun tryLock(): Boolean = synchronized(lock) {
        if (owner != null || waiters.isNotEmpty()) return false
        owner = TRIED
        true
    }

    /** Takes the gate, waiting for it while another holds it. */
    suspend fun lock() {
        val job = coroutineContext[Job]
        val me: Any = job ?: Any()
        synchronized(lock) {
            val holder = owner
            check(job == null || holder !is Job || !job.isWithin(holder)) { "vault gate re-entered" }
            if (holder == null && waiters.isEmpty()) {
                owner = me
                return
            }
        }
        suspendCancellable<Unit> { cont ->
            val queued = synchronized(lock) {
                when {
                    owner == null && waiters.isEmpty() -> {
                        // Freed meanwhile: taken now, and the suspension returns at once
                        if (cont.claim(Result.success(Unit), passOn)) owner = me
                        false
                    }
                    cont.isActive -> {
                        waiters.addLast(Waiter(cont, me))
                        true
                    }
                    else -> false
                }
            }
            if (queued) cont.invokeOnCancellation { synchronized(lock) { waiters.removeAll { it.cont === cont } } }
        }
    }

    /** Gives the gate to the first coroutine still waiting, or frees it. */
    fun unlock() {
        var next: Waiter? = null
        synchronized(lock) {
            check(owner != null) { "the vault gate is not held" }
            while (next == null) {
                val waiter = waiters.removeFirstOrNull() ?: break
                // Taken under the lock: a waiter cancelled from here on is handed the gate all the
                // same, finds itself cancelled when it is to run, and passes it on
                if (waiter.cont.claim(Result.success(Unit), passOn)) next = waiter
            }
            owner = next?.owner
        }
        next?.cont?.dispatchClaimed()
    }

    // For a waiter given the gate that turns out to be cancelled before it runs
    private val passOn: (Unit) -> Unit = { unlock() }

    /** Runs [action] holding the gate. */
    suspend inline fun <T> withLock(action: () -> T): T {
        lock()
        try {
            return action()
        } finally {
            unlock()
        }
    }

    /** How many wait for the gate. */
    internal val waiting: Int get() = synchronized(lock) { waiters.size }

    private companion object {
        // The holder by tryLock
        val TRIED = Any()
    }
}
