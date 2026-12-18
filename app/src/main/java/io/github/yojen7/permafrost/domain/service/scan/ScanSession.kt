package io.github.yojen7.permafrost.domain.service.scan

import io.github.yojen7.permafrost.core.qr.QRFrameAssembler
import io.github.yojen7.permafrost.core.qr.QRFrameAssembler.FrameResult
import java.util.concurrent.atomic.AtomicLong

/**
 * Turns camera frames into [ScannedPayload]s: joins them with [QRFrameAssembler], then classifies
 * the result with [ScanPayloadClassifier]. The Sign PSBT scanner runs on this.
 *
 * The frames are dropped as soon as a scan finishes, so whatever was scanned isn't kept here, and
 * the next frame starts a new scan. Joining can be slow: call [receive] off the main thread.
 * [invalidate] ends the current scan generation without waiting for an in-flight decode.
 */
class ScanSession internal constructor(
    private val onDecode: (() -> Unit)? = null,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val stallTimeoutMs: Long = DEFAULT_STALL_TIMEOUT_MS,
) {
    constructor() : this(null)

    /** What one frame did to the scan. */
    sealed interface Update {
        /** Accepted; more frames are needed. [label] is the progress in words, e.g. `42% BC-UR`. */
        data class Progress(val percent: Int, val label: String) : Update

        /** The scan finished. Frames that can't be joined finish it too, as [ScannedPayload.Invalid]. */
        class Complete(val payload: ScannedPayload) : Update

        /** Not part of this scan, or a part already counted. */
        data object Ignored : Update
    }

    private val assembler = QRFrameAssembler()
    private val generation = AtomicLong(0)
    // Guarded by this
    private var assembledGeneration = 0L

    // When a part was last accepted; written under the monitor, read by expireIfStalled on the
    // main thread, so it is volatile. null: no partial scan.
    @Volatile
    private var lastAcceptedMs: Long? = null

    /** Starts a new generation without acquiring the decode lock; safe to call on the main thread. */
    fun invalidate(): Long = generation.incrementAndGet()

    /** True if [forGeneration] is still the current scan generation. */
    fun isCurrent(forGeneration: Long): Boolean = generation.get() == forGeneration

    /** The current scan generation; frames seen now carry it to [receive]. */
    fun currentGeneration(): Long = generation.get()

    /**
     * The one stall rule: a partial animated scan with no accepted part for [stallTimeoutMs] is
     * over. The host's timer calls this and only shows the result; [receive] applies the same rule
     * to the next frame. Ends the generation (without taking the decode lock, so it is safe on the
     * main thread) and returns true if it expired a scan; the host then clears the stale frames.
     */
    fun expireIfStalled(): Boolean {
        val last = lastAcceptedMs ?: return false
        if (!stalled(last, clockMs())) return false
        lastAcceptedMs = null
        invalidate()
        return true
    }

    private fun stalled(last: Long, now: Long) = now - last >= stallTimeoutMs

    fun receive(text: String): Update = receive(text, generation.get())

    @Synchronized
    fun receive(text: String, forGeneration: Long): Update {
        val current = generation.get()
        if (current != forGeneration) {
            if (assembledGeneration != current) {
                resetAssembler()
                assembledGeneration = current
            }
            return Update.Ignored
        }
        if (assembledGeneration != forGeneration) {
            resetAssembler()
            assembledGeneration = forGeneration
        }
        // Reset a stalled partial animated scan once no part has been accepted within stallTimeoutMs
        val now = clockMs()
        val last = lastAcceptedMs
        if (last != null && stalled(last, now)) {
            resetAssembler()
        }
        return try {
            onDecode?.invoke()
            val update = when (val result = assembler.receive(text)) {
                is FrameResult.Progress -> {
                    lastAcceptedMs = now
                    Update.Progress(result.percent, assembler.progressLabel)
                }
                is FrameResult.Ignored -> Update.Ignored
                is FrameResult.Failed -> unreadable(result.reason)
                is FrameResult.Complete -> {
                    resetAssembler()
                    Update.Complete(ScanPayloadClassifier.classify(result.payload))
                }
            }
            if (generation.get() != forGeneration) Update.Ignored else update
        } catch (e: Throwable) {
            // Nothing should get here, but an exception would end the camera's frame loop for good,
            // and an Error (say, an OutOfMemoryError) would crash the app. If the generation moved
            // meanwhile, drop the stale failure; otherwise report an unreadable scan.
            if (generation.get() != forGeneration) Update.Ignored
            else unreadable(ScanPayloadClassifier.UNREADABLE_QR)
        } finally {
            val after = generation.get()
            if (after != forGeneration) {
                resetAssembler()
                assembledGeneration = after
            }
        }
    }

    /** Clears frames left from an invalidated generation without disturbing a newer active one. */
    @Synchronized
    fun clearStale() {
        val current = generation.get()
        if (assembledGeneration != current) {
            resetAssembler()
            assembledGeneration = current
        }
    }

    /** Forget the frames received so far. */
    @Synchronized
    fun reset() {
        val current = generation.incrementAndGet()
        resetAssembler()
        assembledGeneration = current
    }

    private fun resetAssembler() {
        assembler.reset()
        lastAcceptedMs = null
    }

    private fun unreadable(reason: String): Update {
        resetAssembler()
        return Update.Complete(ScannedPayload.Invalid(InvalidKind.UNREADABLE, reason))
    }

    companion object {
        /** Reset an incomplete animated QR if no new part arrives within this window. */
        internal const val DEFAULT_STALL_TIMEOUT_MS = 10_000L
    }
}
