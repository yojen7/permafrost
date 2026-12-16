package io.github.yojen7.permafrost.core.run

import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.PriorityQueue
import java.util.concurrent.CopyOnWriteArrayList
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
        val clamped = delayMs.coerceAtMost(MAX_DELAY_MS)
        val timer = synchronized(timers) { Timer(now + clamped, made++, task).also { timers.add(it) } }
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
            // A child on the real pool can finish without posting a step to this test loop.
            val wait = if (next == null) minOf(10L, left) else minOf(left, next.at - now)
            val step = ready.poll(wait.coerceAtLeast(0), TimeUnit.MILLISECONDS)
            if (step != null) step.run() else if (next != null) advanceBy(next.at - now)
        }
    }
}

/**
 * JUnit rule that captures every error routed to [crash] (including default-Scope coroutine
 * failures, [Step] runtime errors, cancel-handler errors and pool errors) and fails the test after
 * it finishes if any unexpected crash was recorded.
 */
class CrashRule : TestRule {
    private val recorded = CopyOnWriteArrayList<Throwable>()

    /** Crashes recorded so far without clearing them. */
    val crashes: List<Throwable> get() = recorded.toList()

    /** Returns and clears all recorded crashes, for tests that expect one. */
    fun drain(): List<Throwable> = ArrayList<Throwable>().also { out ->
        while (recorded.isNotEmpty()) {
            try {
                out += recorded.removeAt(0)
            } catch (_: IndexOutOfBoundsException) {
                break
            }
        }
    }

    /** Throws the first recorded crash, if any. */
    fun checkNoCrashes() {
        val first = recorded.firstOrNull() ?: return
        val error = AssertionError("Unexpected crash in coroutine runtime: $first", first)
        for (other in recorded.drop(1)) error.addSuppressed(other)
        throw error
    }

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            recorded.clear()
            val previous = onCrash
            onCrash = { recorded += it }
            var testFailure: Throwable? = null
            try {
                base.evaluate()
            } catch (e: Throwable) {
                testFailure = e
                throw e
            } finally {
                onCrash = previous
                if (testFailure == null) {
                    checkNoCrashes()
                } else {
                    for (c in recorded) testFailure.addSuppressed(c)
                }
            }
        }
    }
}

/**
 * Runs [block] as a coroutine on a [TestLoop] driven by the calling thread, and returns its value once
 * it and every coroutine launched in its scope have ended (kotlinx's runBlocking). What any of them
 * throws, other than a cancellation, cancels the rest and is thrown here. Timers and default
 * launches use this test loop. Explicit Dispatch.background launches use the real pool.
 */
fun <T> runBlocking(block: suspend Scope.() -> T): T {
    val loop = TestLoop()
    val failure = AtomicReference<Throwable?>()
    lateinit var scope: Scope
    scope = Scope(loop) { e ->
        failure.compareAndSet(null, e)
        scope.cancel()
    }
    val previousCrash = onCrash
    onCrash = { e ->
        failure.compareAndSet(null, e)
        scope.cancel()
    }
    var result: Result<T>? = null
    try {
        scope.launch {
            result = runCatching { scope.block() }.onFailure { scope.cancel() }
        }
        loop.runUntil { !scope.job.hasChildren }
    } finally {
        onCrash = previousCrash
    }
    failure.get()?.let { throw it }
    return result!!.getOrThrow()
}

/** Runs every step at once, on the thread that starts or resumes it (kotlinx's Dispatchers.Unconfined). */
object Unconfined : Dispatcher() {
    override fun isDispatchNeeded() = false

    override fun dispatch(task: Runnable) = task.run()

    override fun schedule(delayMs: Long, task: Runnable): Removable = Pool.schedule(delayMs, task)
}
