package com.gorunjinian.metrovault.core.qr

import com.gorunjinian.bcur.ResultType
import com.gorunjinian.bcur.UR
import com.gorunjinian.bcur.URDecoder

/**
 * A fully assembled scan, still in its transport form. Nothing here knows what the content means:
 * [com.gorunjinian.metrovault.domain.service.scan.ScanPayloadClassifier] decides that.
 */
sealed interface AssembledQR {
    /** One plain QR. */
    class Text(val text: String) : AssembledQR

    /** A BC-UR of any registry type, undecoded. [isMultipart] when it arrived fountain-coded. */
    class Ur(val ur: UR, val isMultipart: Boolean) : AssembledQR
}

/**
 * Joins scanned QR frames into one [AssembledQR]: a BC-UR, single-part or fountain-coded (via
 * bcur-kotlin), or a single plain QR. Permafrost reads no BBQr and no `p1/n` text animation; their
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
    private var urDecoder: URDecoder? = null
    private var urFramesAccepted = 0

    /** True once a second frame is needed: a multi-part UR scan in progress. */
    val isAnimated: Boolean
        get() = urFramesAccepted > 1 || (urDecoder?.expectedPartCount ?: 0) > 1

    /** Short progress text for the viewfinder, e.g. `42% BC-UR`. */
    val progressLabel: String
        get() = urDecoder?.let { "${(it.estimatedPercentComplete * 100).toInt().coerceIn(0, 100)}% BC-UR" }
            ?: "Scanning..."

    /** Feed one decoded frame: the QR's text as ZXing decoded it. */
    fun receive(text: String): FrameResult {
        if (completed != null || text.isEmpty()) return FrameResult.Ignored
        if (urDecoder != null) return receiveUr(text)
        if (!text.startsWith("ur:", ignoreCase = true)) return complete(AssembledQR.Text(text))
        urDecoder = URDecoder()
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
        if (!text.startsWith("ur:", ignoreCase = true)) return FrameResult.Ignored
        val decoder = urDecoder ?: return FrameResult.Ignored
        // bcur sizes its decoder by the part count the first frame declares, without a limit: one
        // `ur:bytes/1-2000000000/…` frame would exhaust the memory. bcur checks that the count in
        // the fragment matches this one, so bounding this one bounds both.
        if (declaredUrPartCount(text) > MAX_UR_PARTS) {
            return FrameResult.Failed("This BC-UR has too many parts.")
        }
        // False for a different UR type or a part that added nothing new; throws on bad bytewords.
        val accepted = try {
            decoder.receivePart(text)
        } catch (_: Exception) {
            false
        }
        if (!accepted) return FrameResult.Ignored
        urFramesAccepted++

        val result = decoder.result ?: return FrameResult.Progress(
            (decoder.estimatedPercentComplete * 100).toInt().coerceIn(0, 99)
        )
        val ur = result.ur
        return if (result.type == ResultType.SUCCESS && ur != null) {
            complete(AssembledQR.Ur(ur, isMultipart = urFramesAccepted > 1 || decoder.expectedPartCount > 1))
        } else {
            FrameResult.Failed("The BC-UR frames couldn't be joined.")
        }
    }

    private fun complete(payload: AssembledQR): FrameResult {
        completed = payload
        return FrameResult.Complete(payload)
    }

    /** The part count a multi-part UR frame declares (`ur:<type>/<seq>-<count>/…`); 1 when single-part. */
    private fun declaredUrPartCount(text: String): Long {
        val count = UR_SEQUENCE.find(text)?.groupValues?.get(1) ?: return 1
        return count.toLongOrNull() ?: Long.MAX_VALUE
    }

    private companion object {
        /** The sequence component of a multi-part UR. Group 1 is the part count. */
        val UR_SEQUENCE = Regex("^ur:[^/]+/\\d+-(\\d+)/", RegexOption.IGNORE_CASE)

        /** At 100 bytes a part (Sparrow's default) that is 1 MB, more than a camera scans in practice. */
        const val MAX_UR_PARTS = 10_000
    }
}
