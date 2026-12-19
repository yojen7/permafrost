package io.github.yojen7.permafrost.core.qr

import io.github.yojen7.permafrost.core.qr.ur.UrEncoder
import io.github.yojen7.permafrost.core.qr.ur.UrTypes

/**
 * Encodes a signed PSBT as BC-UR `ur:crypto-psbt` ([UrTypes.SIGNED_PSBT]), the one format Sparrow
 * reads back.
 */
object PSBTQREncoder {

    /**
     * Prepares [psbt] (the signed PSBT's bytes) as one QR, or as fountain-coded frames rendered on demand with a
     * bounded cache when it doesn't fit in one. No Bitmap is made per frame: the longest frame is
     * checked against QR capacity and frame 0 is encoded. Null if it can't be encoded.
     *
     * @param density Controls QR code density: LOW (easy scan), MEDIUM (balanced), HIGH (dense)
     */
    fun generateSmartPSBTQR(psbt: ByteArray, density: QRDensity = QRDensity.MEDIUM): AnimatedQRResult? {
        return try {
            if (psbt.isEmpty()) return null
            val frameStrings = urFrames(psbt, density)
            if (frameStrings.isEmpty()) return null
            val result = AnimatedQRResult(frameStrings)
            // Pure fountain parts have identical fragment length and monotonically non-decreasing
            // sequence-number length, so the last frame is the longest. Verifying it guarantees
            // every frame fits QR capacity without pre-rendering the whole sequence.
            if (frameStrings.size > 1 && QRCodeGenerator.encodeModules(frameStrings.last()) == null) {
                return null
            }
            if (result.modules(0) == null) return null
            result
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /**
     * The text of each frame [generateSmartPSBTQR] draws for [psbt] at [density], upper case:
     * one single-part UR when the PSBT fits one fragment, else the fountain-coded parts 1 to
     * seqLen, which the animation loops.
     */
    internal fun urFrames(psbt: ByteArray, density: QRDensity): List<String> {
        val (maxFragmentLen, minFragmentLen) = DensitySettings.getURFragmentLengths(density)
        return UrEncoder.encode(UrTypes.SIGNED_PSBT, psbt, maxFragmentLen, minFragmentLen).map { it.uppercase() }
    }
}
