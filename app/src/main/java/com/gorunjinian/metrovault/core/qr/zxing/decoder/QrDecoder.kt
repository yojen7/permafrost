package com.gorunjinian.metrovault.core.qr.zxing.decoder

/**
 * Reads a QR code from an image with ZXing's decoder (see NOTICE): binarized with its local
 * (hybrid) thresholding, the finder and alignment patterns located, the grid sampled, errors
 * corrected, and a mirrored reading tried when the first fails. Only the numeric, alphanumeric
 * and byte modes are read, byte mode as ISO-8859-1: Permafrost's payloads are ASCII.
 */
object QrDecoder {

    /**
     * The text of the QR code in [luminance], [width] by [height] samples row by row: dark on
     * light, else light on dark. Null when none reads, or the image is under 40 by 40.
     */
    fun decode(luminance: ByteArray, width: Int, height: Int): String? = decode(luminance, width, height, true)

    /** As [decode]; light-on-dark codes only when [alsoInverted]. */
    internal fun decode(luminance: ByteArray, width: Int, height: Int, alsoInverted: Boolean): String? {
        val image = try {
            HybridBinarizer.binarize(luminance, width, height)
        } catch (_: ReaderException) {
            return null
        }
        return read(image) ?: if (alsoInverted) {
            // The same binarized image inverted: no second binarization
            image.flip()
            read(image)
        } else {
            null
        }
    }

    private fun read(image: BitMatrix): String? = try {
        Decoder.decode(Detector(image).detect())
    } catch (_: ReaderException) {
        null
    }
}
