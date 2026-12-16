package io.github.yojen7.permafrost.core.run

/** One answer, given once and waited for (kotlinx's CompletableDeferred). */
internal class OneShot<T> {
    // Guarded by this
    private var done = false
    private var taken = false
    private var answer: T? = null
    private val waiters = ArrayList<CancellableContinuation<T>>()

    /** Whether a completed non-null answer is still held here (for tests). */
    internal val hasAnswer: Boolean get() = synchronized(this) { answer != null }

    /** Gives the answer, and resumes those waiting for it; only the first call does. */
    fun complete(value: T): Boolean {
        val waiting = synchronized(this) {
            if (done) return false
            done = true
            if (!taken) answer = value
            waiters.toList().also { waiters.clear() }
        }
        for (waiter in waiting) waiter.resume(value)
        return true
    }

    /** The answer, once given; cancelling the coroutine ends the wait. */
    suspend fun await(): T = await(cancellable = true)

    /**
     * The answer, once given, and clears it from this slot so it is not kept here. For a single
     * taker: a later [await] or [take] is an error.
     */
    suspend fun take(): T = try {
        await(cancellable = true)
    } finally {
        synchronized(this) {
            taken = true
            answer = null
        }
    }

    /** The answer, once given, whatever becomes of the waiting coroutine meanwhile. */
    internal suspend fun awaitNonCancellable(): T = await(cancellable = false)

    @Suppress("UNCHECKED_CAST")
    private suspend fun await(cancellable: Boolean): T {
        synchronized(this) {
            check(!taken) { "answer already taken" }
            if (done) return answer as T
        }
        val wait: (CancellableContinuation<T>) -> Unit = { cont ->
            val given = registerOrRead(cont)
            if (given != null) {
                cont.resumeWith(given)
            } else {
                cont.invokeOnCancellation { synchronized(this) { waiters.remove(cont) } }
            }
        }
        return if (cancellable) suspendCancellable(wait) else suspendUncancellable(wait)
    }

    /** A completed null is a result too. Capture it before a concurrent take clears the slot. */
    @Suppress("UNCHECKED_CAST")
    internal fun registerOrRead(cont: CancellableContinuation<T>): Result<T>? = synchronized(this) {
        check(!taken) { "answer already taken" }
        if (done) Result.success(answer as T) else {
            waiters += cont
            null
        }
    }
}

/**
 * The newest value not yet taken: a new one replaces it (kotlinx's conflated Channel). One taker at
 * a time.
 */
internal class LatestSlot<T : Any> {
    // Guarded by this
    private var value: T? = null
    private var closed = false
    private var taker: CancellableContinuation<T?>? = null

    /** Hands [value] to the taker waiting, or keeps it in place of any value not yet taken. Nothing once closed. */
    fun offer(value: T) {
        val given: CancellableContinuation<T?>
        synchronized(this) {
            if (closed) return
            val waiting = taker
            taker = null
            if (waiting == null || !waiting.claim(Result.success(value), null)) {
                this.value = value
                return
            }
            given = waiting
        }
        given.dispatchClaimed()
    }

    /** The newest value, waiting for one if there is none; null once closed. */
    suspend fun take(): T? {
        synchronized(this) {
            value?.let {
                value = null
                return it
            }
            if (closed) return null
        }
        return suspendCancellable { cont ->
            var now: T? = null
            var ready = false
            synchronized(this) {
                now = value
                value = null
                ready = now != null || closed
                if (!ready) {
                    check(taker == null) { "one taker at a time" }
                    taker = cont
                }
            }
            if (ready) {
                cont.resume(now)
            } else {
                cont.invokeOnCancellation { synchronized(this) { if (taker === cont) taker = null } }
            }
        }
    }

    /** Drops any value not taken, and wakes a waiting taker with null. */
    fun close() {
        val waiting = synchronized(this) {
            closed = true
            value = null
            taker.also { taker = null }
        }
        waiting?.resume(null)
    }
}

/**
 * Blocking work started on the background pool and never cancelled, such as a PBKDF2 that can't be
 * stopped half way: [await] waits for its value, [join] for its end whatever becomes of the caller.
 */
internal class Work<T> private constructor() {
    private val end = OneShot<Result<T>>()

    /** Its value, or what it threw; cancelling the coroutine ends the wait, not the work. */
    suspend fun await(): T = end.await().getOrThrow()

    /** Returns once the work has ended, even in a coroutine that is cancelled. */
    suspend fun join() {
        end.awaitNonCancellable()
    }

    companion object {
        fun <T> start(block: () -> T): Work<T> {
            val work = Work<T>()
            Dispatch.background.dispatch {
                try {
                    work.end.complete(runCatching(block))
                } catch (e: Throwable) {
                    crash(e)
                }
            }
            return work
        }
    }
}
