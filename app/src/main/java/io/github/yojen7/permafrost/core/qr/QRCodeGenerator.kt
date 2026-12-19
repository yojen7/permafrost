package io.github.yojen7.permafrost.core.qr

import android.graphics.Bitmap
import android.graphics.Color
import io.github.yojen7.permafrost.core.qr.zxing.common.ErrorCorrectionLevel
import io.github.yojen7.permafrost.core.qr.zxing.encoder.QrEncoder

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

    /** An [n]-module grid centred on [size] pixels, raised to fit the code and its margin. */
    internal class Scale(n: Int, size: Int) {
        val multiple: Int
        val padding: Int

        /** The width of the code itself, in pixels. */
        val span: Int

        init {
            val output = maxOf(size, n + 2 * MARGIN)
            multiple = output / (n + 2 * MARGIN)
            padding = (output - n * multiple) / 2
            span = n * multiple
        }
    }

    /**
     * Row [y] of the drawing of [modules], true for the foreground. The app's drawings and the
     * golden identity test all use it, so what the test records is what the app shows.
     */
    internal fun fillRow(modules: Array<BooleanArray>, scale: Scale, size: Int, y: Int, out: BooleanArray) {
        val my = y - scale.padding
        if (my !in 0 until scale.span) {
            out.fill(false, 0, size)
            return
        }
        val moduleRow = modules[my / scale.multiple]
        for (x in 0 until size) {
            val mx = x - scale.padding
            out[x] = mx in 0 until scale.span && moduleRow[mx / scale.multiple]
        }
    }

    /** Drawn a row at a time, so no full-frame pixel buffer is made. */
    fun generateQRCode(
        content: String,
        size: Int = 768,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE
    ): Bitmap? {
        if (size <= 0) return null
        val modules = encodeModules(content) ?: return null
        return try {
            val scale = Scale(modules.size, size)
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
            val row = BooleanArray(size)
            val rowPixels = IntArray(size)
            for (y in 0 until size) {
                fillRow(modules, scale, size, y, row)
                for (x in 0 until size) rowPixels[x] = if (row[x]) foregroundColor else backgroundColor
                bitmap.setPixels(rowPixels, 0, size, 0, y, size, 1)
            }
            bitmap
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun generateAddressQRCode(address: String, size: Int = 768): Bitmap? {
        return generateQRCode("bitcoin:$address", size)
    }
}
