package com.gorunjinian.metrovault.core.run

import kotlin.coroutines.Continuation
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.createCoroutineUnintercepted
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/**
 * A suspended coroutine, waiting to be resumed (kotlinx's CancellableContinuation). The first of
 * resume and cancel wins: a resume after a cancel is ignored, a second resume is an error. When the
 * coroutine's job is cancelled while it waits, the handler given to [invokeOnCancellation] runs at
 * once, on the cancelling thread, before the coroutine is resumed with the cancellation. A value
 * that finds the job cancelled by the time the coroutine is to run is not handed over (prompt
 * cancellation, [continueWith]).
 *
 * It may be resumed or cancelled from any thread. Its state is under its own monitor, and nothing is
 * called while that is held.
 */
class CancellableContinuation<T> internal constructor(
    private val cont: Continuation<T>,
    cancellable: Boolean,
    // While the app moves off kotlinx (KotlinxBridge.kt): the outcome goes to a kotlinx
    // continuation, which has suspended the kotlinx coroutine and dispatches it
    private val handOver: ((Result<T>, ((T) -> Unit)?) -> Unit)? = null,
) : Continuation<T> {
    override val context: CoroutineContext get() = cont.context

    // A job only when the wait is cancellable
    private val job: Job? = if (cancellable) cont.context[Job] else null

    // Guarded by this
    private var outcome: Result<T>? = null // null while waiting
    private var cancelled = false
    private var suspended = handOver != null // the coroutine has suspended here
    private var delivered = false // the outcome has gone to the coroutine, or is on its way
    private var handlerSet = false
    private var handler: ((CancellationException) -> Unit)? = null
    private var dropped: ((T) -> Unit)? = null

    /** Still waiting: neither resumed nor cancelled. */
    val isActive: Boolean get() = synchronized(this) { outcome == null }

    val isCancelled: Boolean get() = synchronized(this) { cancelled }

    /**
     * Runs [handler] when this is cancelled while waiting: at once, on the cancelling thread, before
     * the coroutine is resumed. At once if it is cancelled already; never if it was resumed. One only.
     */
    fun invokeOnCancellation(handler: (CancellationException) -> Unit) {
        val cause: CancellationException
        synchronized(this) {
            check(!handlerSet) { "one cancellation handler only" }
            handlerSet = true
            val now = outcome
            if (now == null) {
                this.handler = handler
                return
            }
            if (!cancelled) return
            cause = now.exceptionOrNull() as CancellationException
        }
        handler(cause)
    }

    override fun resumeWith(result: Result<T>) {
        if (claim(result, null)) dispatchClaimed()
    }

    /** Resumes the coroutine with [value], unless it was cancelled. */
    fun resume(value: T) = resumeWith(Result.success(value))

    /**
     * The first half of a resume, for a caller that holds a lock: takes [result] unless this is
     * resumed or cancelled already, and says whether it did. [dispatchClaimed] then hands it over,
     * once the lock is let go. [dropped] gets the value if the job turns out to be cancelled when the
     * coroutine is to run.
     */
    internal fun claim(result: Result<T>, dropped: ((T) -> Unit)?): Boolean = synchronized(this) {
        if (outcome != null) {
            check(cancelled) { "resumed twice" }
            return false
        }
        outcome = result
        this.dropped = dropped
        true
    }

    /** Hands the claimed outcome to the coroutine, if it has suspended (else [getResult] returns it). */
    internal fun dispatchClaimed(direct: Boolean = false) {
        val result: Result<T>
        val dropped: ((T) -> Unit)?
        synchronized(this) {
            if (!suspended || delivered) return
            delivered = true
            result = outcome!!
            dropped = this.dropped
        }
        job?.forget(this)
        if (handOver != null) {
            handOver.invoke(result, dropped)
        } else {
            continueWith(cont, result, cancellable = job != null, direct = direct, dropped = dropped)
        }
    }

    /** For a timer on the dispatcher's own thread: the step runs in place. */
    internal fun resumeDirect(value: T) {
        if (claim(Result.success(value), null)) dispatchClaimed(direct = true)
    }

    /** From the job: the handler first, then the coroutine, resumed with [cause]. */
    internal fun cancel(cause: CancellationException) {
        val handler: ((CancellationException) -> Unit)?
        synchronized(this) {
            if (outcome != null) return
            outcome = Result.failure(cause)
            cancelled = true
            handler = this.handler
            this.handler = null
        }
        handler?.invoke(cause)
        dispatchClaimed()
    }

    internal fun start() {
        job?.register(this)?.let { cancel(it) }
    }

    /** The suspension's end: the outcome if it came already (and the job isn't cancelled), else suspended. */
    internal fun getResult(): Any? {
        val result: Result<T>
        val dropped: ((T) -> Unit)?
        synchronized(this) {
            val now = outcome
            if (now == null) {
                suspended = true
                return COROUTINE_SUSPENDED
            }
            delivered = true
            result = now
            dropped = this.dropped
        }
        job?.forget(this)
        val cause = if (result.isSuccess) job?.cancellation() else null
        if (cause != null) {
            dropped?.invoke(result.getOrThrow())
            throw cause
        }
        return result.getOrThrow()
    }

    /** [suspendCancellable]'s block threw: nothing is handed over from here on. */
    internal fun abandon() {
        synchronized(this) { delivered = true }
        job?.forget(this)
    }
}

/**
 * Suspends the coroutine until [block]'s continuation is resumed, or the coroutine's job is
 * cancelled (kotlinx's suspendCancellableCoroutine). A job cancelled already ends it at once.
 */
suspend fun <T> suspendCancellable(block: (CancellableContinuation<T>) -> Unit): T = suspendWith(true, block)

/** The same, but the job's cancellation neither ends the wait nor stops the value (kotlinx's NonCancellable). */
internal suspend fun <T> suspendUncancellable(block: (CancellableContinuation<T>) -> Unit): T =
    suspendWith(false, block)

private suspend fun <T> suspendWith(cancellable: Boolean, block: (CancellableContinuation<T>) -> Unit): T {
    // A kotlinx coroutine's wait, while the app moves over: kotlinx's own (KotlinxBridge.kt)
    if (!isOurs(coroutineContext)) return kotlinxSuspendWith(cancellable, block)
    return suspendCoroutineUninterceptedOrReturn { uCont ->
        val cont = CancellableContinuation(uCont, cancellable)
        cont.start()
        try {
            block(cont)
        } catch (e: Throwable) {
            cont.abandon()
            throw e
        }
        cont.getResult()
    }
}

/**
 * Runs [block] on [dispatcher] and returns its result to the caller, on the caller's dispatcher
 * (kotlinx's withContext). Run in place when the caller is on [dispatcher] already.
 *
 * Cancellation, as kotlinx's: a caller cancelled already does not start [block]. Cancelling the caller
 * while [block] runs cancels the block's job, which stops only what checks it; blocking work runs to
 * its end, and the caller waits for it. Then the caller gets the cancellation, not the value, and the
 * value is dropped (prompt cancellation). An exception from [block] reaches the caller as it is.
 */
suspend fun <T> withContext(dispatcher: Dispatcher, block: suspend () -> T): T {
    val context = coroutineContext
    // A kotlinx coroutine's call, while the app moves over: kotlinx's own (KotlinxBridge.kt)
    if (!isOurs(context)) return kotlinxWithContext(dispatcher, block)
    val callerJob = context[Job]
    callerJob?.cancellation()?.let { throw it }
    if (context[ContinuationInterceptor] === dispatcher) {
        val value = block()
        callerJob?.cancellation()?.let { throw it }
        return value
    }
    return suspendCoroutineUninterceptedOrReturn { caller ->
        val job = callerJob?.child() ?: Job(null)
        val back = Back(caller, dispatcher + job, job)
        continueWith(block.createCoroutineUnintercepted(back), Result.success(Unit), cancellable = true)
        back.getResult()
    }
}

private const val UNDECIDED = 0
private const val SUSPENDED = 1
private const val RETURNED = 2

/** Where a [withContext] block ends: back to its caller, which waits for it uncancellably. */
private class Back<T>(
    private val caller: Continuation<T>,
    override val context: CoroutineContext,
    private val job: Job,
) : Continuation<T> {
    // Guarded by this
    private var state = UNDECIDED
    private var result: Result<T>? = null

    override fun resumeWith(result: Result<T>) {
        // A cancelled block's value goes no further; its exception does
        val cause = if (result.isSuccess) job.cancellation() else null
        val back = if (cause != null) Result.failure(cause) else result
        job.end()
        val suspended = synchronized(this) {
            if (state == SUSPENDED) {
                true
            } else {
                this.result = back
                state = RETURNED
                false
            }
        }
        if (suspended) continueWith(caller, back, cancellable = true)
    }

    fun getResult(): Any? {
        val returned = synchronized(this) {
            if (state == UNDECIDED) {
                state = SUSPENDED
                return COROUTINE_SUSPENDED
            }
            result!!
        }
        return returned.getOrThrow()
    }
}

/**
 * Suspends for [ms] (kotlinx's delay): not at all for 0 or less. Cancelling the coroutine takes the
 * timer back at once.
 */
suspend fun delay(ms: Long) {
    if (ms <= 0) return
    suspendCancellable<Unit> { cont ->
        val dispatcher = cont.context[ContinuationInterceptor] as? Dispatcher ?: Pool
        val timer = dispatcher.schedule(ms) { cont.resumeDirect(Unit) }
        cont.invokeOnCancellation { timer.remove() }
    }
}
