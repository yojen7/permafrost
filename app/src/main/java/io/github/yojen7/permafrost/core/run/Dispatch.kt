package io.github.yojen7.permafrost.core.run

import android.os.Handler
import android.os.Looper
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.Continuation
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.intrinsics.intercepted

/*
 * Permafrost's own coroutine runtime, in place of kotlinx-coroutines: only what the app uses, built
 * on the standard library's suspend functions (kotlin.coroutines). Where the app relies on how
 * kotlinx 1.11.0 behaves, this behaves the same, and a test in core/run says so:
 *  - a step that may run on the current thread runs at once, through the thread's trampoline;
 *  - a value that arrives for a coroutine cancelled meanwhile is not handed to it;
 *  - a cancelled continuation's handler runs at once, on the cancelling thread;
 *  - State, VaultGate, OneShot, LatestSlot and Work as their files say.
 * State is kept under one small monitor per object, not in lock-free chains: simple beats fast here.
 */

/** Takes back something scheduled or registered. */
fun interface Removable {
    fun remove()
}

/**
 * Where a coroutine's steps run: a thread, or a pool of them. It is the coroutine's
 * [ContinuationInterceptor], so a coroutine resumed through the standard library's own functions
 * runs here too.
 */
abstract class Dispatcher : ContinuationInterceptor {
    final override val key: CoroutineContext.Key<*> get() = ContinuationInterceptor

    /**
     * Whether a step that starts on the current thread has to be handed to [dispatch]. When it
     * doesn't, it runs at once, through the thread's [Trampoline].
     */
    open fun isDispatchNeeded(): Boolean = true

    /** Runs [task] later, on this dispatcher's thread or threads. */
    abstract fun dispatch(task: Runnable)

    /** Runs [task] on this dispatcher's thread after [delayMs]. */
    abstract fun schedule(delayMs: Long, task: Runnable): Removable

    final override fun <T> interceptContinuation(continuation: Continuation<T>): Continuation<T> =
        Intercepted(continuation)
}

/** A coroutine resumed by the standard library (not by this runtime's own suspensions): no cancellation check. */
private class Intercepted<T>(private val cont: Continuation<T>) : Continuation<T> {
    override val context: CoroutineContext get() = cont.context
    override fun resumeWith(result: Result<T>) = continueWith(cont, result, cancellable = false)
}

/** The app's dispatchers. */
object Dispatch {
    /**
     * The main thread, always through a message to its looper, so never inside the call that
     * resumed it. The messages are asynchronous: no sync barrier holds them back.
     */
    val main: Dispatcher = Main(immediate = false)

    /** The main thread: at once when already on it (through the trampoline), else as [main]. */
    val mainImmediate: Dispatcher = Main(immediate = true)

    /**
     * Blocking work off the main thread: PBKDF2, key derivation, file reads and writes, QR decoding.
     * One pool of [Pool.THREADS] threads, for what kotlinx ran on its Default and IO dispatchers.
     */
    val background: Dispatcher = Pool
}

internal class Main(
    private val immediate: Boolean,
    private val onMainThread: () -> Boolean = { Looper.myLooper() === Looper.getMainLooper() },
    private val post: (Runnable) -> Unit = { check(handler.post(it)) { "Main queue closed" } },
    private val postDelayed: (Runnable, Long) -> Unit = { task, ms ->
        check(handler.postDelayed(task, ms)) { "Main queue closed" }
    },
    private val remove: (Runnable) -> Unit = { handler.removeCallbacks(it) },
) : Dispatcher() {
    override fun isDispatchNeeded() = !immediate || !onMainThread()

    override fun dispatch(task: Runnable) {
        post(task)
    }

    override fun schedule(delayMs: Long, task: Runnable): Removable {
        postDelayed(task, delayMs.coerceAtMost(MAX_DELAY_MS))
        return Removable { remove(task) }
    }

    private companion object {
        // Made when first used, so that JVM tests that never touch the main thread need no looper
        val handler: Handler by lazy { Handler.createAsync(Looper.getMainLooper()) }
    }
}

/**
 * Four threads, enough for a PBKDF2, a fingerprint, a file and a QR frame at once. Nothing in the app
 * blocks a pool thread waiting for another pool task, so a fixed pool can't deadlock. Its tasks are
 * this runtime's steps, which catch everything (a scheduled executor would swallow what they throw).
 */
internal object Pool : Dispatcher() {
    const val THREADS = 4
    private val made = AtomicInteger()
    private val executor = ScheduledThreadPoolExecutor(THREADS) { task ->
        Thread(task, "pf-bg-${made.incrementAndGet()}").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }

    override fun dispatch(task: Runnable) = executor.execute(task)

    override fun schedule(delayMs: Long, task: Runnable): Removable {
        val timer = executor.schedule(task, delayMs.coerceAtMost(MAX_DELAY_MS), TimeUnit.MILLISECONDS)
        return Removable { timer.cancel(false) }
    }
}

// kotlinx's cap for the main looper's delays: uptime plus this can't overflow
internal const val MAX_DELAY_MS = Long.MAX_VALUE / 2

/**
 * The steps that run at once on a thread ([Dispatcher.isDispatchNeeded] false). The first runs in
 * place; any that start while it runs wait in this thread's queue, in order, until it has suspended
 * or ended (kotlinx's unconfined event loop, DispatchedContinuation.executeUnconfined). A step
 * posted to a looper or a pool runs outside it, as in kotlinx.
 */
internal object Trampoline {
    private val queue = ThreadLocal<ArrayDeque<Runnable>?>()

    fun run(step: Runnable) {
        queue.get()?.let {
            it.addLast(step)
            return
        }
        val steps = ArrayDeque<Runnable>()
        queue.set(steps)
        try {
            step.run()
            while (true) (steps.removeFirstOrNull() ?: break).run()
        } finally {
            queue.remove()
        }
    }
}

/**
 * Runs the next step of [cont]'s coroutine, resumed with [result], on the coroutine's dispatcher.
 *
 * @param cancellable a value for a coroutine whose job is cancelled by the time the step runs is not
 *   handed to it: it is resumed with the cancellation instead, and [dropped] is given the value
 *   (kotlinx's prompt cancellation). The job is checked when the step runs, not when the value
 *   arrives. An exception is handed over as it is.
 * @param direct the caller is a timer already on the dispatcher's thread: the step runs in place.
 */
internal fun <T> continueWith(
    cont: Continuation<T>,
    result: Result<T>,
    cancellable: Boolean,
    direct: Boolean = false,
    dropped: ((T) -> Unit)? = null,
) {
    val dispatcher = cont.context[ContinuationInterceptor]
    if (dispatcher !is Dispatcher) {
        // Not a coroutine of this runtime: resumed as the standard library resumes it
        cont.intercepted().resumeWith(result)
        return
    }
    val step = Step(cont, result, cancellable, dropped)
    when {
        direct -> step.run()
        dispatcher.isDispatchNeeded() -> try {
            dispatcher.dispatch(step)
        } catch (failure: Exception) {
            // The queue refused the step. Unwind this waiter locally so the producer can
            // resume its other waiters. A dropped gate handoff must pass to the next owner.
            Trampoline.run {
                if (result.isSuccess && dropped != null) {
                    try {
                        dropped(result.getOrThrow())
                    } catch (cleanup: Throwable) {
                        crash(cleanup)
                    }
                }
                Step(cont, Result.failure(result.exceptionOrNull() ?: failure), false, null).run()
            }
        }
        else -> Trampoline.run(step)
    }
}

private class Step<T>(
    private val cont: Continuation<T>,
    private val result: Result<T>,
    private val cancellable: Boolean,
    private val dropped: ((T) -> Unit)?,
) : Runnable {
    override fun run() {
        try {
            val cause = if (cancellable && result.isSuccess) cont.context[Job]?.cancellation() else null
            if (cause == null) {
                cont.resumeWith(result)
            } else {
                @Suppress("UNCHECKED_CAST")
                dropped?.invoke(result.getOrNull() as T)
                cont.resumeWith(Result.failure(cause))
            }
        } catch (e: Throwable) {
            // A coroutine's own failure goes to its completion; this is the runtime's, or a handler's
            crash(e)
        }
    }
}

/** Test-only failure sink consulted by [crash] before the thread's uncaught exception handler. */
@Volatile
internal var onCrash: ((Throwable) -> Unit)? = null

/**
 * Where a failure no one catches goes: the thread's uncaught exception handler, which on Android
 * ends the app. This is kotlinx's last resort (CoroutineExceptionHandlerImpl); the Android
 * pre-handler kotlinx calls first acts only on API 26 and 27.
 */
internal fun crash(e: Throwable) {
    onCrash?.let { sink ->
        sink(e)
        return
    }
    val thread = Thread.currentThread()
    try {
        thread.uncaughtExceptionHandler?.uncaughtException(thread, e)
    } catch (_: Throwable) {
        // The JVM ignores what an uncaught exception handler throws, and so does this
    }
}
