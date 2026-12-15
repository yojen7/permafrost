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
class ScanSession internal constructor(private val onDecode: (() -> Unit)? = null) {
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

    /** Starts a new generation without acquiring the decode lock; safe to call on the main thread. */
    fun invalidate(): Long = generation.incrementAndGet()

    fun receive(text: String): Update = receive(text, generation.get())

    @Synchronized
    fun receive(text: String, forGeneration: Long): Update {
        val current = generation.get()
        if (current != forGeneration) {
            if (assembledGeneration != current) {
                assembler.reset()
                assembledGeneration = current
            }
            return Update.Ignored
        }
        if (assembledGeneration != forGeneration) {
            assembler.reset()
            assembledGeneration = forGeneration
        }
        return try {
            onDecode?.invoke()
            val update = when (val result = assembler.receive(text)) {
                is FrameResult.Progress -> Update.Progress(result.percent, assembler.progressLabel)
                is FrameResult.Ignored -> Update.Ignored
                is FrameResult.Failed -> unreadable(result.reason)
                is FrameResult.Complete -> {
                    assembler.reset()
                    Update.Complete(ScanPayloadClassifier.classify(result.payload))
                }
            }
            if (generation.get() != forGeneration) Update.Ignored else update
        } catch (e: Throwable) {
            // Nothing should get here, but an exception would end the camera's frame loop for good,
            // and an Error (say, an OutOfMemoryError) would crash the app. If the generation moved
            // meanwhile, drop the stale failure; otherwise report an unreadable scan.
            if (generation.get() != forGeneration) Update.Ignored
            else unreadable("This QR code couldn't be read.")
        } finally {
            val after = generation.get()
            if (after != forGeneration) {
                assembler.reset()
                assembledGeneration = after
            }
        }
    }

    /** Clears frames left from an invalidated generation without disturbing a newer active one. */
    @Synchronized
    fun clearStale() {
        val current = generation.get()
        if (assembledGeneration != current) {
            assembler.reset()
            assembledGeneration = current
        }
    }

    /** Forget the frames received so far. */
    @Synchronized
    fun reset() {
        val current = generation.incrementAndGet()
        assembler.reset()
        assembledGeneration = current
    }

    private fun unreadable(reason: String): Update {
        assembler.reset()
        return Update.Complete(ScannedPayload.Invalid(InvalidKind.UNREADABLE, reason))
    }
}
