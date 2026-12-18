package io.github.yojen7.permafrost.core.qr

import io.github.yojen7.permafrost.core.qr.ur.UrDecoder

/**
 * A fully assembled scan, still in its transport form. Nothing here knows what the content means:
 * [io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier] decides that.
 */
sealed interface AssembledQR {
    /** One plain QR. */
    class Text(val text: String) : AssembledQR

    /** A BC-UR of any registry type, undecoded. [isMultipart] when it arrived fountain-coded. */
    class Ur(val ur: io.github.yojen7.permafrost.core.qr.ur.Ur, val isMultipart: Boolean) : AssembledQR
}

/**
 * Joins scanned QR frames into one [AssembledQR]: a BC-UR, single-part or fountain-coded (via
 * [UrDecoder]), or a single plain QR. Permafrost reads no BBQr and no `p1/n` text animation; their
 * frames are plain QRs here, which the classifier refuses.
 *
 * The first frame fixes the transport. Frames that belong to something else (another UR type, a
 * stray plain QR mid-animation) are [FrameResult.Ignored] rather than restarting the scan, so a
 * camera that briefly catches a neighboring code doesn't lose progress. Call [reset] to start over.
 *
 * Not thread-safe: feed frames from one coroutine. Fountain decoding can be slow enough to stall
 * the UI thread, so call it off the main thread.
 */
class QRFrameAssembler {

    /** What one frame did to the scan. */
    sealed interface FrameResult {
        /** Accepted; more frames are needed. [percent] is 0-99. */
        data class Progress(val percent: Int) : FrameResult

        /** The payload is complete. Later frames are ignored until [reset]. */
        class Complete(val payload: AssembledQR) : FrameResult

        /** Not part of this scan, or a part already counted. */
        data object Ignored : FrameResult

        /** The frames cannot be joined. The caller should [reset] and scan again. */
        data class Failed(val reason: String) : FrameResult
    }

    private var completed: AssembledQR? = null

    /** Set once the first frame was a UR: the scan joins UR parts from then on. */
    private var urDecoder: UrDecoder? = null
    private var urFramesAccepted = 0

    /** True once a second frame is needed: a multi-part UR scan in progress. */
    val isAnimated: Boolean
        get() = urFramesAccepted > 1 || (urDecoder?.partCount ?: 0) > 1

    /** Short progress text for the viewfinder, e.g. `42% BC-UR`. */
    val progressLabel: String
        get() = urDecoder?.let { "${it.percent}% BC-UR" }
            ?: "Scanning..."

    /** Feed one decoded frame: the QR's text as ZXing decoded it. */
    fun receive(text: String): FrameResult {
        if (completed != null || text.isEmpty()) return FrameResult.Ignored
        if (urDecoder != null) return receiveUr(text)
        if (!text.startsWith("ur:", ignoreCase = true)) return complete(AssembledQR.Text(text))
        urDecoder = UrDecoder()
        val result = receiveUr(text)
        // A malformed first UR frame shouldn't lock the scan into UR mode.
        if (result == FrameResult.Ignored) reset()
        return result
    }

    /** Forget every frame so the next one starts a new scan. */
    fun reset() {
        completed = null
        urDecoder = null
        urFramesAccepted = 0
    }

    private fun receiveUr(text: String): FrameResult {
        val decoder = urDecoder ?: return FrameResult.Ignored
        return when (val result = decoder.receive(text)) {
            UrDecoder.Result.Ignored -> FrameResult.Ignored
            UrDecoder.Result.Taken -> {
                urFramesAccepted++
                FrameResult.Progress(decoder.percent)
            }
            is UrDecoder.Result.Complete -> {
                urFramesAccepted++
                complete(AssembledQR.Ur(result.ur, isMultipart = urFramesAccepted > 1 || decoder.partCount > 1))
            }
            // A part count that would size the decoder past its limit (one `ur:bytes/1-2000000000/…`
            // frame), parts that contradict each other, or a joined message that isn't the one declared
            is UrDecoder.Result.Failed -> FrameResult.Failed(
                when (result.failure) {
                    UrDecoder.Failure.TOO_MANY_PARTS -> "This BC-UR has too many parts."
                    UrDecoder.Failure.TOO_LARGE -> "This BC-UR is too large."
                    else -> "The BC-UR frames couldn't be joined."
                }
            )
        }
    }

    private fun complete(payload: AssembledQR): FrameResult {
        completed = payload
        return FrameResult.Complete(payload)
    }
}
