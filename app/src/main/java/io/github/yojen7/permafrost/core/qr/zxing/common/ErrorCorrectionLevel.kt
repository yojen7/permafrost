// Copyright 2007 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): ZXing 3.5.4's ErrorCorrectionLevel.java in Kotlin.

package io.github.yojen7.permafrost.core.qr.zxing.common

/**
 * See ISO 18004:2006, 6.5.1. The four error correction levels defined by the QR code standard,
 * with the two bits that encode each in a symbol's format information.
 *
 * @author Sean Owen
 */
enum class ErrorCorrectionLevel(val bits: Int) {
    /** L = ~7% correction */
    L(0x01),

    /** M = ~15% correction */
    M(0x00),

    /** Q = ~25% correction */
    Q(0x03),

    /** H = ~30% correction */
    H(0x02);

    companion object {
        private val FOR_BITS = arrayOf(M, L, H, Q)

        /** The level the two format bits [bits] encode. */
        @JvmStatic
        fun forBits(bits: Int): ErrorCorrectionLevel = FOR_BITS.getOrNull(bits) ?: throw IllegalArgumentException()
    }
}
