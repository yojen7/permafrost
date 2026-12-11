package com.gorunjinian.metrovault.core.qr

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Facade for QR code utilities - delegates to specialized modules.
 *
 * This object provides backward-compatible access to all QR code functionality.
 * For new code, consider using the specialized classes directly:
 * - [QRCodeGenerator] - Basic QR bitmap generation
 * - [PSBTQREncoder] - PSBT encoding to QR formats
 */
object QRCodeUtils {

    // ==================== Basic QR Generation (delegates to QRCodeGenerator) ====================

    /**
     * Generates QR code bitmap from text.
     */
    fun generateQRCode(
        content: String,
        size: Int = 768,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE
    ): Bitmap? = QRCodeGenerator.generateQRCode(content, size, foregroundColor, backgroundColor)

    /**
     * Generates QR code for Bitcoin address with bitcoin: URI prefix
     */
    fun generateAddressQRCode(address: String, size: Int = 768): Bitmap? =
        QRCodeGenerator.generateAddressQRCode(address, size)

    // ==================== PSBT Encoding (delegates to PSBTQREncoder) ====================

    /**
     * Smart QR code generation that automatically handles large PSBTs.
     */
    fun generateSmartPSBTQR(
        psbt: String,
        size: Int = 768,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE,
        format: OutputFormat = OutputFormat.UR_LEGACY,
        density: QRDensity = QRDensity.MEDIUM
    ): AnimatedQRResult? = PSBTQREncoder.generateSmartPSBTQR(
        psbt, size, foregroundColor, backgroundColor, format, density
    )
}
