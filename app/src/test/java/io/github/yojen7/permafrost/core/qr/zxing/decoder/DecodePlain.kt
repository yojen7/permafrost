package io.github.yojen7.permafrost.core.qr.zxing.decoder

/** Dark on light only, as ZXing's QRCodeReader read an image: QrDecoder.decode without its retries. */
internal fun decodePlain(luminance: ByteArray, width: Int, height: Int): String? = try {
    Decoder.decode(Detector(HybridBinarizer.binarize(luminance, width, height)).detect())
} catch (_: ReaderException) {
    null
}
