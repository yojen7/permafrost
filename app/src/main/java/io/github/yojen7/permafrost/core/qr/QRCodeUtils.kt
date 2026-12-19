package io.github.yojen7.permafrost.core.qr

import android.graphics.Bitmap
import android.graphics.Color

/** Delegates to [QRCodeGenerator] and [PSBTQREncoder]. */
object QRCodeUtils {

    fun generateQRCode(
        content: String,
        size: Int = 768,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE
    ): Bitmap? = QRCodeGenerator.generateQRCode(content, size, foregroundColor, backgroundColor)

    /** The QR of [address] with the `bitcoin:` URI prefix. */
    fun generateAddressQRCode(address: String, size: Int = 768): Bitmap? =
        QRCodeGenerator.generateAddressQRCode(address, size)

    fun generateSmartPSBTQR(
        psbt: ByteArray,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE,
        density: QRDensity = QRDensity.MEDIUM
    ): AnimatedQRResult? = PSBTQREncoder.generateSmartPSBTQR(
        psbt, foregroundColor, backgroundColor, density
    )
}
