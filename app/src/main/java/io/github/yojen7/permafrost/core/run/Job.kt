package io.github.yojen7.permafrost.core.run

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.intrinsics.createCoroutineUnintercepted

/**
 * A coroutine's job, or a scope's. Cancelling it cancels its children and the one place where its
 * coroutine waits, at once and on the cancelling thread; from that moment it is not active. Every
 * job is a supervisor: a child that fails cancels neither it nor the child's siblings.
 *
 * Its state is under its own monitor. Nothing is called while that is held.
 */
class Job internal constructor(internal val parent: Job?) : AbstractCoroutineContextElement(Job) {
    companion object Key : CoroutineContext.Key<Job>

    // Guarded by this
    private var cause: CancellationException? = null
    private var ended = false
    private val children = LinkedHashSet<Job>()
    private var waiter: CancellableContinuation<*>? = null

    /** False once the job is cancelled (from that moment, not when its coroutine ends), and once its coroutine has ended. */
    val isActive: Boolean get() = synchronized(this) { cause == null && !ended }

    /** Its coroutine has ended, and so have its children. */
    internal val isCompleted: Boolean get() = synchronized(this) { ended && children.isEmpty() }

    internal val hasChildren: Boolean get() = synchronized(this) { children.isNotEmpty() }

    /** Cancels the job and its children. Nothing happens if it is cancelled already, or has ended. */
    fun cancel() = cancel(CancellationException("Job was cancelled"))

    internal fun cancel(cancellation: CancellationException) {
        var first: Throwable? = null
        cancel(cancellation) { e -> if (first == null) first = e }
        first?.let(::crash)
    }

    private fun cancel(cancellation: CancellationException, onError: (Throwable) -> Unit) {
        val kids: List<Job>
        val waiting: CancellableContinuation<*>?
        synchronized(this) {
            if (cause != null || ended) return
            cause = cancellation
            kids = children.toList()
            waiting = waiter
            waiter = null
        }
        for (kid in kids) kid.cancel(cancellation, onError)
        try {
            waiting?.cancel(cancellation)
        } catch (e: Throwable) {
            onError(e)
        }
    }

    /** Why the job was cancelled; null while it is not. */
    internal fun cancellation(): CancellationException? = synchronized(this) { cause }

    /** A new child; cancelled at once when this job is. */
    internal fun child(): Job {
        val kid = Job(this)
        val cancelled = synchronized(this) {
            if (cause == null) children += kid
            cause
        }
        if (cancelled != null) kid.cancel(cancelled)
        return kid
    }

    /** Its coroutine has ended: the job leaves its parent. */
    internal fun end() {
        synchronized(this) {
            ended = true
            waiter = null
        }
        parent?.drop(this)
    }

    private fun drop(kid: Job) = synchronized(this) { children -= kid }

    /**
     * [cont] is where the job's coroutine now waits, until [forget]; the job's cancellation, if it is
     * cancelled already, else null.
     */
    internal fun register(cont: CancellableContinuation<*>): CancellationException? = synchronized(this) {
        if (cause == null) {
            check(waiter == null) { "a coroutine waits in one place at a time" }
            waiter = cont
        }
        cause
    }

    internal fun forget(cont: CancellableContinuation<*>) = synchronized(this) {
        if (waiter === cont) waiter = null
    }

    /** Whether this job is [other] or one of its descendants. */
    internal fun isWithin(other: Job): Boolean = generateSequence(this) { it.parent }.any { it === other }
}

/**
 * Where coroutines are launched, each with a child of [job]. One that fails ends no other: what it
 * throws, if not a cancellation, goes to [onFailure], by default [crash].
 */
class Scope(private val dispatcher: Dispatcher, private val onFailure: (Throwable) -> Unit = ::crash) {
    val job = Job(null)

    /**
     * Starts [block] on [dispatcher]. When that needs no dispatch from here (the main thread's
     * immediate dispatcher, on the main thread), the block runs before this returns, up to where it
     * first suspends; inside another step it runs once that step has suspended or ended. A scope
     * that is cancelled starts nothing: the block never runs.
     *
     * [onEnd], when given, runs exactly once when the launch finishes — whether [block] ended,
     * threw, was cancelled before starting, or never ran because this scope was already cancelled.
     */
    fun launch(
        dispatcher: Dispatcher = this.dispatcher,
        onEnd: (() -> Unit)? = null,
        block: suspend () -> Unit,
    ): Job {
        val job = this.job.child()
        val end = Launched(dispatcher + job, job, onFailure, onEnd)
        if (!job.isActive) {
            end.resumeWith(Result.failure(job.cancellation()!!))
            return job
        }
        continueWith(block.createCoroutineUnintercepted(end), Result.success(Unit), cancellable = true)
        return job
    }

    /** Cancels every coroutine launched here, and all that would be. */
    fun cancel() = job.cancel()
}

private class Launched(
    override val context: CoroutineContext,
    private val job: Job,
    private val onFailure: (Throwable) -> Unit,
    private val onEnd: (() -> Unit)?,
) : Continuation<Unit> {
    override fun resumeWith(result: Result<Unit>) {
        try {
            try {
                onEnd?.invoke()
            } catch (e: Throwable) {
                onFailure(e)
            }
            val failure = result.exceptionOrNull()
            if (failure != null && failure !is CancellationException) onFailure(failure)
        } finally {
            // Parent completion must include secret cleanup and failure reporting.
            job.end()
        }
    }
}

/** Throws the cancellation if the current coroutine's job is cancelled. */
suspend fun ensureActive() {
    coroutineContext[Job]?.cancellation()?.let { throw it }
}
