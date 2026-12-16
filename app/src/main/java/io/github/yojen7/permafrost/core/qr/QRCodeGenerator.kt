package io.github.yojen7.permafrost.core.qr

import android.graphics.Bitmap
import android.graphics.Color
import io.github.yojen7.permafrost.core.qr.zxing.common.ErrorCorrectionLevel
import io.github.yojen7.permafrost.core.qr.zxing.encoder.QrEncoder

/**
 * Basic QR code module and bitmap generation utilities.
 */
object QRCodeGenerator {

    /** The quiet zone around the code, in modules. */
    internal const val MARGIN = 1

    /** Encodes [content] to a square QR module grid at error correction M, or null if invalid/too large. */
    internal fun encodeModules(content: String): Array<BooleanArray>? {
        if (content.isEmpty()) return null
        return try {
            QrEncoder.encode(content, ErrorCorrectionLevel.M)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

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
     * Generates QR code bitmap from text, writing one row at a time from the module matrix to
     * avoid full-frame temporary pixel buffers.
     */
    fun generateQRCode(
        content: String,
        size: Int = 768,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE
    ): Bitmap? {
        if (size <= 0) return null
        val modules = encodeModules(content) ?: return null
        return try {
            val n = modules.size
            val output = maxOf(size, n + 2 * MARGIN)
            val multiple = output / (n + 2 * MARGIN)
            val padding = (output - n * multiple) / 2
            val span = n * multiple
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
            val rowPixels = IntArray(size)
            for (y in 0 until size) {
                val my = y - padding
                if (my in 0 until span) {
                    val moduleRow = modules[my / multiple]
                    for (x in 0 until size) {
                        val mx = x - padding
                        rowPixels[x] = if (mx in 0 until span && moduleRow[mx / multiple]) {
                            foregroundColor
                        } else {
                            backgroundColor
                        }
                    }
                } else {
                    rowPixels.fill(backgroundColor)
                }
                bitmap.setPixels(rowPixels, 0, size, 0, y, size, 1)
            }
            bitmap
        } catch (_: IllegalArgumentException) {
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
