package com.gorunjinian.metrovault.core.run

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/*
 * For the move off kotlinx-coroutines only, and deleted with it. While the app moves over, code on
 * this runtime is still called from coroutines on kotlinx's. Where withContext, ensureActive or a
 * suspension (suspendCancellable, and so State, OneShot, VaultGate, delay...) is called from a
 * kotlinx coroutine, it hands over to kotlinx's own,
 * so the call behaves as the kotlinx one it replaced: kotlinx's cancellation, checked against
 * kotlinx's job, and the value delivered through kotlinx's dispatcher.
 */

/** Whether [context] is a coroutine of this runtime. */
internal fun isOurs(context: CoroutineContext): Boolean = context[ContinuationInterceptor] is Dispatcher

/** [withContext] in a kotlinx coroutine: kotlinx's withContext, onto [dispatcher]. */
internal suspend fun <T> kotlinxWithContext(dispatcher: Dispatcher, block: suspend () -> T): T =
    kotlinx.coroutines.withContext(OnDispatcher(dispatcher)) { block() }

/** [ensureActive] in a kotlinx coroutine. */
internal fun kotlinxEnsureActive(context: CoroutineContext) = context.ensureActive()

/**
 * [suspendCancellable] (or, not [cancellable], [suspendUncancellable]) in a kotlinx coroutine:
 * kotlinx's suspension, with this runtime's continuation in front of it for [block]. A cancel of
 * the kotlinx job cancels it at once, on the cancelling thread, so its handler runs there; a value
 * it is given goes to kotlinx's continuation, and if kotlinx drops it (the job cancelled before the
 * coroutine runs), so is it here: `dropped` gets it.
 */
internal suspend fun <T> kotlinxSuspendWith(cancellable: Boolean, block: (CancellableContinuation<T>) -> Unit): T =
    if (cancellable) {
        suspendCancellableCoroutine { kotlinx ->
            val cont = CancellableContinuation(kotlinx, false) { result, dropped ->
                val value = result.getOrElse { null }
                @Suppress("UNCHECKED_CAST")
                when {
                    result.isFailure -> kotlinx.resumeWith(result)
                    dropped == null -> kotlinx.resume(value as T)
                    else -> kotlinx.resume(value as T) { _, given, _ -> dropped(given) }
                }
            }
            kotlinx.invokeOnCancellation { cause ->
                cont.cancel(cause as? CancellationException ?: CancellationException("cancelled", cause))
            }
            block(cont)
        }
    } else {
        suspendCoroutine { kotlinx -> block(CancellableContinuation(kotlinx, false) { result, _ -> kotlinx.resumeWith(result) }) }
    }

/** A State as a kotlinx flow, for the keep-awake timer while it is built from kotlinx's operators. */
internal fun <T> ReadState<T>.asFlow(): Flow<T> = flow { this@asFlow.collect { emit(it) } }

// One of this runtime's dispatchers, as kotlinx's
private class OnDispatcher(val dispatcher: Dispatcher) : CoroutineDispatcher() {
    override fun isDispatchNeeded(context: CoroutineContext) = dispatcher.isDispatchNeeded()
    override fun dispatch(context: CoroutineContext, block: Runnable) = dispatcher.dispatch(block)
    override fun equals(other: Any?) = other is OnDispatcher && other.dispatcher === dispatcher
    override fun hashCode() = System.identityHashCode(dispatcher)
}
