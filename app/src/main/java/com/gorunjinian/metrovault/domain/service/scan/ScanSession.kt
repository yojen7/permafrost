package com.gorunjinian.metrovault.domain.service.scan

import com.gorunjinian.metrovault.core.logging.AppLog
import com.gorunjinian.metrovault.core.qr.QRFrameAssembler
import com.gorunjinian.metrovault.core.qr.QRFrameAssembler.FrameResult

/**
 * Turns camera frames into [ScannedPayload]s: joins them with [QRFrameAssembler], then classifies
 * the result with [ScanPayloadClassifier]. The Sign PSBT scanner runs on this.
 *
 * The frames are dropped as soon as a scan finishes, so whatever was scanned isn't kept here, and
 * the next frame starts a new scan. Joining can be slow: call [receive] off the main thread.
 */
class ScanSession {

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

    @Synchronized
    fun receive(text: String): Update = try {
        when (val result = assembler.receive(text)) {
            is FrameResult.Progress -> Update.Progress(result.percent, assembler.progressLabel)
            is FrameResult.Ignored -> Update.Ignored
            is FrameResult.Failed -> unreadable(result.reason)
            is FrameResult.Complete -> {
                assembler.reset()
                Update.Complete(ScanPayloadClassifier.classify(result.payload))
            }
        }
    } catch (e: Throwable) {
        // Nothing should get here, but an exception would end the camera's frame loop for good,
        // and an OutOfMemoryError or StackOverflowError (an oversized or deeply nested UR or CBOR
        // payload inside bcur) would crash the app. Either becomes an unreadable scan.
        AppLog.e(TAG, e) { "Scan failed: ${e::class.simpleName}" }
        unreadable("This QR code couldn't be read.")
    }

    /** Forget the frames received so far. */
    @Synchronized
    fun reset() = assembler.reset()

    private fun unreadable(reason: String): Update {
        assembler.reset()
        return Update.Complete(ScannedPayload.Invalid(InvalidKind.UNREADABLE, reason))
    }

    private companion object {
        const val TAG = "ScanSession"
    }
}
