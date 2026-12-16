package io.github.yojen7.permafrost.core.qr

import android.graphics.Color
import io.github.yojen7.permafrost.core.qr.ur.UrEncoder
import io.github.yojen7.permafrost.core.qr.ur.UrTypes
import java.util.Base64

/**
 * Encodes a signed PSBT as BC-UR `ur:crypto-psbt` ([UrTypes.SIGNED_PSBT]), the one format Sparrow
 * reads back.
 */
object PSBTQREncoder {

    /**
     * Prepares [psbt] (base64) as one QR, or as fountain-coded frames rendered on demand with a
     * bounded cache when it doesn't fit in one. Null if it can't be encoded.
     *
     * @param density Controls QR code density: LOW (easy scan), MEDIUM (balanced), HIGH (dense)
     */
    fun generateSmartPSBTQR(
        psbt: String,
        size: Int = 768,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE,
        density: QRDensity = QRDensity.MEDIUM
    ): AnimatedQRResult? = generateURPsbtQRv1(psbt, size, foregroundColor, backgroundColor, density)

    /**
     * The text of each frame [generateSmartPSBTQR] draws for [psbt] at [density], upper case:
     * one single-part UR when the PSBT fits one fragment, else the fountain-coded parts 1 to
     * seqLen, which the animation loops.
     */
    internal fun urFrames(psbt: ByteArray, density: QRDensity): List<String> {
        val (maxFragmentLen, minFragmentLen) = DensitySettings.getURFragmentLengths(density)
        return UrEncoder.encode(UrTypes.SIGNED_PSBT, psbt, maxFragmentLen, minFragmentLen).map { it.uppercase() }
    }

    /**
     * Prepares QR frame strings in BC-UR v1 format (ur:crypto-psbt/) without allocating a Bitmap
     * per frame. Validates the longest frame (last) fits QR capacity and warms frame 0.
     */
    private fun generateURPsbtQRv1(
        psbt: String,
        @Suppress("UNUSED_PARAMETER") size: Int = 768,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE,
        density: QRDensity = QRDensity.MEDIUM
    ): AnimatedQRResult? {
        return try {
            val bytes = Base64.getDecoder().decode(psbt)
            if (bytes.isEmpty()) return null
            val frameStrings = urFrames(bytes, density)
            if (frameStrings.isEmpty()) return null

            val result = AnimatedQRResult(
                frameTexts = frameStrings,
                totalParts = frameStrings.size,
                isAnimated = frameStrings.size > 1,
                recommendedFrameDelayMs = if (frameStrings.size > 5) 600 else 500,
                foregroundColor = foregroundColor,
                backgroundColor = backgroundColor,
            )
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
}
