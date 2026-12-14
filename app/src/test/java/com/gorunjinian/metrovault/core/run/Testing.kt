package com.gorunjinian.metrovault.core.run

import java.util.PriorityQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * A dispatcher for tests: a queue of steps run by the thread that made it, when that thread says so,
 * and a clock that moves only when it is moved. Other threads may dispatch to it.
 *
 * @param immediate a step started on the loop's own thread needs no dispatch and runs at once, as
 *   on the main thread's immediate dispatcher; from any other thread it is queued.
 */
class TestLoop(private val immediate: Boolean = false) : Dispatcher() {
    private val thread = Thread.currentThread()
    private val ready = LinkedBlockingQueue<Runnable>()
    private val timers = PriorityQueue<Timer>(compareBy<Timer>({ it.at }, { it.order }))
    private var made = 0L

    private class Timer(val at: Long, val order: Long, val task: Runnable)

    /** The loop's clock, in milliseconds. */
    @Volatile
    var now = 0L
        private set

    override fun isDispatchNeeded() = !immediate || Thread.currentThread() !== thread

    override fun dispatch(task: Runnable) {
        ready.add(task)
    }

    override fun schedule(delayMs: Long, task: Runnable): Removable {
        val timer = synchronized(timers) { Timer(now + delayMs, made++, task).also { timers.add(it) } }
        return Removable { synchronized(timers) { timers.remove(timer) } }
    }

    val readyCount: Int get() = ready.size

    val timerCount: Int get() = synchronized(timers) { timers.size }

    /** Runs the steps that are ready, and those they make ready, until none is. */
    fun runUntilIdle() {
        while (true) (ready.poll() ?: return).run()
    }

    /** Moves the clock on by [ms], running each timer when its time comes and every step in between. */
    fun advanceBy(ms: Long) {
        val end = now + ms
        runUntilIdle()
        while (true) {
            val timer = synchronized(timers) { timers.peek()?.takeIf { it.at <= end }?.also { timers.poll() } } ?: break
            now = timer.at
            timer.task.run()
            runUntilIdle()
        }
        now = end
    }

    /**
     * Runs steps until [done], waiting for those other threads dispatch; when there is nothing to
     * wait for but a timer, the clock moves on to it. Fails after [timeoutMs].
     */
    fun runUntil(timeoutMs: Long = 30_000, done: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (true) {
            runUntilIdle()
            if (done()) return
            val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (left <= 0) throw AssertionError("still running after $timeoutMs ms")
            val next = synchronized(timers) { timers.peek() }
            val wait = if (next == null) left else minOf(left, next.at - now)
            val step = ready.poll(wait.coerceAtLeast(0), TimeUnit.MILLISECONDS)
            if (step != null) step.run() else if (next != null) advanceBy(next.at - now)
        }
    }
}

/**
 * Runs [block] as a coroutine on a [TestLoop] driven by the calling thread, and returns its value once
 * it and every coroutine launched in its scope have ended (kotlinx's runBlocking). What any of them
 * throws, other than a cancellation, cancels the rest and is thrown here.
 */
fun <T> runBlocking(block: suspend Scope.() -> T): T {
    val loop = TestLoop()
    val failure = AtomicReference<Throwable?>()
    lateinit var scope: Scope
    scope = Scope(loop) { e ->
        failure.compareAndSet(null, e)
        scope.cancel()
    }
    var result: Result<T>? = null
    scope.launch {
        result = runCatching { scope.block() }.onFailure { scope.cancel() }
    }
    loop.runUntil { !scope.job.hasChildren }
    failure.get()?.let { throw it }
    return result!!.getOrThrow()
}

/** Runs every step at once, on the thread that starts or resumes it (kotlinx's Dispatchers.Unconfined). */
object Unconfined : Dispatcher() {
    override fun isDispatchNeeded() = false

    override fun dispatch(task: Runnable) = task.run()
}
