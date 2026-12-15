package io.github.yojen7.permafrost.core.run

/** A value that can be read, and followed as it changes (kotlinx's StateFlow). */
interface ReadState<out T> {
    val value: T

    /**
     * Calls [action] with the value now, before suspending at all, then with each later value that is
     * not equal (==) to the one this collector was last given. A collector that wakes late gets only
     * the newest value: those in between are skipped. [action] runs on the collecting coroutine's
     * dispatcher, whichever thread wrote the value. Ends only by cancellation.
     */
    suspend fun collect(action: suspend (T) -> Unit): Nothing

    /** The first value, as [collect] would give them, for which [predicate] is true. */
    suspend fun first(predicate: (T) -> Boolean): T
}

/** The first value that is not null (kotlinx's filterNotNull().first()). */
suspend fun <T : Any> ReadState<T?>.firstNotNull(): T = first { it != null }!!

/**
 * A value that can be read and written from any thread. Writing a value equal (==) to the current
 * one changes nothing and wakes no one (kotlinx's MutableStateFlow, whose state is also under one
 * monitor).
 */
class State<T>(initial: T) : ReadState<T> {
    private val lock = Any()

    @Volatile
    private var current: T = initial

    // Guarded by lock
    private val collectors = ArrayList<Collector>()

    /** One collector: whether a value was written since it last looked, or where it waits for one. */
    private class Collector {
        var written = false
        var waiting: CancellableContinuation<Unit>? = null
    }

    override var value: T
        get() = current
        set(value) {
            write(ANY, value)
        }

    /** Sets [update] if the value is [expect] (==), and says whether it was. */
    @PublishedApi
    internal fun compareAndSet(expect: T, update: T): Boolean = write(expect, update)

    /** Sets the value [transform] makes of the current one, again until no other write came between. */
    inline fun update(transform: (T) -> T) {
        while (true) {
            val before = value
            if (compareAndSet(before, transform(before))) return
        }
    }

    private fun write(expect: Any?, update: T): Boolean {
        val wake = ArrayList<CancellableContinuation<Unit>>()
        synchronized(lock) {
            val before = current
            if (expect !== ANY && before != expect) return false
            if (before == update) return true
            current = update
            for (c in collectors) {
                val waiting = c.waiting
                if (waiting == null) {
                    c.written = true
                } else {
                    c.waiting = null
                    wake += waiting
                }
            }
        }
        for (waiting in wake) waiting.resume(Unit)
        return true
    }

    override suspend fun collect(action: suspend (T) -> Unit): Nothing {
        follow { action(it); false }
        error("unreachable")
    }

    override suspend fun first(predicate: (T) -> Boolean): T = follow(predicate)

    // kotlinx's StateFlowImpl.collect: read the newest value, check for cancellation, emit if it differs
    // from the last one emitted, then wait for a write
    private suspend inline fun follow(take: (T) -> Boolean): T {
        val me = Collector()
        synchronized(lock) { collectors += me }
        try {
            var last: Any? = NOTHING
            while (true) {
                val now = current
                ensureActive()
                if (last === NOTHING || last != now) {
                    last = now
                    if (take(now)) return now
                }
                awaitWrite(me)
            }
        } finally {
            synchronized(lock) { collectors -= me }
        }
    }

    private suspend fun awaitWrite(me: Collector) {
        synchronized(lock) {
            if (me.written) {
                me.written = false
                return
            }
        }
        suspendCancellable<Unit> { cont ->
            val written = synchronized(lock) {
                if (me.written) {
                    me.written = false
                    true
                } else {
                    me.waiting = cont
                    false
                }
            }
            if (written) {
                cont.resume(Unit)
            } else {
                cont.invokeOnCancellation { synchronized(lock) { if (me.waiting === cont) me.waiting = null } }
            }
        }
    }

    /** How many are collecting now. */
    internal val collectorCount: Int get() = synchronized(lock) { collectors.size }

    private companion object {
        // No expected value: a plain write
        val ANY = Any()

        // Nothing emitted yet
        val NOTHING = Any()
    }
}
