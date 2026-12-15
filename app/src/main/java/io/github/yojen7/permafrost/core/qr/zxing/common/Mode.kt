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

// Changed for Permafrost (yojen7, 2026): ZXing 3.5.4's Mode.java in Kotlin, with only the modes
// of Permafrost's payloads (ASCII text).

package io.github.yojen7.permafrost.core.qr.zxing.common

/**
 * See ISO 18004:2006, 6.4.1, Tables 2 and 3. The modes in which data can be encoded to bits in
 * the QR code standard: those of Permafrost's payloads. [bits] is the mode's four-bit indicator;
 * [characterCountBits] the length of its character count in versions 1-9, 10-26 and 27-40.
 *
 * @author Sean Owen
 */
enum class Mode(private val characterCountBits: IntArray, val bits: Int) {
    TERMINATOR(intArrayOf(0, 0, 0), 0x00), // Not really a mode...
    NUMERIC(intArrayOf(10, 12, 14), 0x01),
    ALPHANUMERIC(intArrayOf(9, 11, 13), 0x02),
    BYTE(intArrayOf(8, 16, 16), 0x04),
    ECI(intArrayOf(0, 0, 0), 0x07); // character counts don't apply

    /**
     * The number of bits used, in a symbol of [version], to encode the count of characters that
     * follow in this mode.
     */
    fun getCharacterCountBits(version: Version): Int {
        val number = version.versionNumber
        return characterCountBits[if (number <= 9) 0 else if (number <= 26) 1 else 2]
    }

    companion object {
        /**
         * The mode encoded by the four bits [bits].
         *
         * @throws IllegalArgumentException if they encode none of these modes
         */
        @JvmStatic
        fun forBits(bits: Int): Mode = entries.firstOrNull { it.bits == bits } ?: throw IllegalArgumentException()
    }
}
