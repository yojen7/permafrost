package com.gorunjinian.metrovault.core.qr

import android.graphics.Color
import android.util.Base64
import com.gorunjinian.bcur.UR
import com.gorunjinian.bcur.UREncoder

/**
 * Encodes a signed PSBT as BC-UR `ur:crypto-psbt`, the one format Sparrow reads back.
 */
object PSBTQREncoder {

    /**
     * Draws [psbt] (base64) as one QR, or as fountain-coded frames when it doesn't fit in one.
     * Null if it can't be drawn; there is no other format to fall back to.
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
        val ur = UR.fromBytes(psbt, "crypto-psbt")
        val (maxFragmentLen, minFragmentLen) = DensitySettings.getURFragmentLengths(density)
        val encoder = UREncoder(ur, maxFragmentLen, minFragmentLen, 0)
        return List(if (encoder.isSinglePart()) 1 else encoder.seqLen) { encoder.nextPart().uppercase() }
    }

    /**
     * Generate QR code(s) in BC-UR v1 format (ur:crypto-psbt/) using URTools library.
     * Uses proper fountain codes for multi-frame encoding.
     * This is the legacy format for wider compatibility with BlueWallet, Sparrow, etc.
     */
    private fun generateURPsbtQRv1(
        psbt: String,
        size: Int = 768,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE,
        density: QRDensity = QRDensity.MEDIUM
    ): AnimatedQRResult? {
        return try {
            val frameStrings = urFrames(Base64.decode(psbt, Base64.NO_WRAP), density)

            if (frameStrings.size == 1) {
                // Single frame - simple case
                val bitmap = QRCodeGenerator.generateQRCode(frameStrings[0], size, foregroundColor, backgroundColor)
                if (bitmap != null) {
                    AnimatedQRResult(
                        frames = listOf(bitmap),
                        totalParts = 1,
                        isAnimated = false
                    )
                } else {
                    null
                }
            } else {
                // Multi-frame with fountain codes: generate QR codes for all frames
                val bitmaps = QRCodeGenerator.generateConsistentQRCodes(frameStrings, size, foregroundColor, backgroundColor)
                if (!bitmaps.isNullOrEmpty()) {
                    AnimatedQRResult(
                        frames = bitmaps,
                        totalParts = bitmaps.size,
                        isAnimated = true,
                        recommendedFrameDelayMs = if (bitmaps.size > 5) 600 else 500
                    )
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
}
