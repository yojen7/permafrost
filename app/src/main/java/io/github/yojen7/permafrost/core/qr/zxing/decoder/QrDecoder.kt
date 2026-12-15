package io.github.yojen7.permafrost.core.qr.zxing.decoder

/**
 * Reads a QR code from an image with ZXing's decoder (see NOTICE): binarized with its local
 * (hybrid) thresholding, the finder and alignment patterns located, the grid sampled, errors
 * corrected, and a mirrored reading tried when the first fails. Only the numeric, alphanumeric
 * and byte modes are read, byte mode as ISO-8859-1: Permafrost's payloads are ASCII.
 */
object QrDecoder {

    /**
     * The text of the QR code in [luminance], [width] by [height] samples row by row, or null
     * when none reads or the image is under 40 by 40. Tried dark on light, then light on dark,
     * then dark on light turned a quarter: ZXing's finder search stops at the first three finder
     * patterns that agree, and data modules can form a false one that comes first in one
     * orientation and not in the other.
     */
    fun decode(luminance: ByteArray, width: Int, height: Int): String? {
        val image = binarize(luminance, width, height) ?: return null
        read(image)?.let { return it }
        // The same binarized image inverted: no second binarization
        image.flip()
        read(image)?.let { return it }
        return read(turned(image, inverted = true))
    }

    /** Dark on light only, as ZXing's QRCodeReader reads an image: for the tests of ZXing's decoder. */
    internal fun decodePlain(luminance: ByteArray, width: Int, height: Int): String? =
        binarize(luminance, width, height)?.let(::read)

    private fun binarize(luminance: ByteArray, width: Int, height: Int): BitMatrix? = try {
        HybridBinarizer.binarize(luminance, width, height)
    } catch (_: ReaderException) {
        null
    }

    /** [image] turned a quarter clockwise, and inverted back when [inverted]. */
    private fun turned(image: BitMatrix, inverted: Boolean): BitMatrix {
        val width = image.width
        val height = image.height
        val turned = BitMatrix(height, width)
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (image.get(x, y) != inverted) turned.set(height - 1 - y, x)
            }
        }
        return turned
    }

    private fun read(image: BitMatrix): String? = try {
        Decoder.decode(Detector(image).detect())
    } catch (_: ReaderException) {
        null
    }
}
