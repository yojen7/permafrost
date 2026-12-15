/*
 * Copyright 2007 ZXing authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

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
