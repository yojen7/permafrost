package com.gorunjinian.metrovault.core.qr

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import com.gorunjinian.metrovault.core.qr.zxing.common.ErrorCorrectionLevel
import com.gorunjinian.metrovault.core.qr.zxing.encoder.QrEncoder

/**
 * Basic QR code bitmap generation utilities.
 */
object QRCodeGenerator {

    /** The quiet zone around the code, in modules. */
    private const val MARGIN = 1

    /**
     * What [generateQRCode] draws, [size] by [size] row by row, true for the foreground: the code
     * at error correction M with a one-module margin, scaled by the largest whole number that
     * fits and centred, as ZXing's QRCodeWriter drew it.
     */
    internal fun draw(content: String, size: Int): BooleanArray {
        require(content.isNotEmpty()) { "Found empty contents" }
        val modules = QrEncoder.encode(content, ErrorCorrectionLevel.M)
        val n = modules.size
        val output = maxOf(size, n + 2 * MARGIN)
        val multiple = output / (n + 2 * MARGIN)
        val padding = (output - n * multiple) / 2
        return BooleanArray(size * size) { i ->
            val x = i % size - padding
            val y = i / size - padding
            x >= 0 && y >= 0 && x < n * multiple && y < n * multiple && modules[y / multiple][x / multiple]
        }
    }

    /**
     * Generates QR code bitmap from text.
     * For large content, returns null - use animated QR generation instead.
     */
    fun generateQRCode(
        content: String,
        size: Int = 768,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE
    ): Bitmap? {
        return try {
            val drawn = draw(content, size)
            val pixels = IntArray(size * size) { if (drawn[it]) foregroundColor else backgroundColor }

            val bitmap = createBitmap(size, size, Bitmap.Config.RGB_565)
            bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
            bitmap
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * Generates multiple QR codes for animated sequences.
     * Uses parallel processing for improved performance with multiple frames.
     */
    fun generateConsistentQRCodes(
        contents: List<String>,
        size: Int = 768,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE
    ): List<Bitmap>? {
        if (contents.isEmpty()) return null

        return try {
            // Use parallel stream for faster multi-frame generation
            val results = contents.parallelStream()
                .map { content ->
                    content to generateQRCode(content, size, foregroundColor, backgroundColor)
                }
                .collect(java.util.stream.Collectors.toList())

            // Check if all succeeded and maintain order
            val bitmaps = results.map { it.second }
            if (bitmaps.all { it != null }) {
                @Suppress("UNCHECKED_CAST")
                bitmaps as List<Bitmap>
            } else {
                null
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * Generates QR code for Bitcoin address with bitcoin: URI prefix
     */
    fun generateAddressQRCode(address: String, size: Int = 768): Bitmap? {
        return generateQRCode("bitcoin:$address", size)
    }
}
