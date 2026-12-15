package io.github.yojen7.permafrost.core.qr.zxing.encoder

import io.github.yojen7.permafrost.core.qr.zxing.common.ErrorCorrectionLevel

/**
 * Encodes text as a QR code with ZXing's encoder (see NOTICE): one segment in the smallest of
 * the numeric, alphanumeric and byte modes that holds the text, byte mode as UTF-8 announced by
 * an ECI, the smallest version that fits, and the mask with the lowest penalty.
 */
object QrEncoder {

    /**
     * The modules of [content] at [ecLevel], row by row, true for dark.
     *
     * @throws IllegalArgumentException if [content] does not fit in a QR code
     */
    fun encode(content: String, ecLevel: ErrorCorrectionLevel): Array<BooleanArray> {
        val matrix = Encoder.encode(content, ecLevel)
        return Array(matrix.height) { y -> BooleanArray(matrix.width) { x -> matrix.get(x, y).toInt() == 1 } }
    }
}
