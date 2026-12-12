/*
 * Copyright 2020 ZXing authors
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

// Changed for Permafrost (yojen7, 2026): converted from ZXing 3.5.4's
// InvertedLuminanceSourceTestCase.java to Kotlin, line for line, because this build compiles
// Java tests against android.jar, which has no java.awt.

package com.google.zxing

import org.junit.Assert
import org.junit.Test
import java.awt.image.BufferedImage

/**
 * Tests [InvertedLuminanceSource].
 */
class InvertedLuminanceSourceTestCase : Assert() {

    @Test
    fun testInverted() {
        val image = BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, 0xFFFFFF)
        val source: LuminanceSource = BufferedImageLuminanceSource(image)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0), source.getRow(0, null))
        val inverted: LuminanceSource = InvertedLuminanceSource(source)
        assertArrayEquals(byteArrayOf(0, 0xFF.toByte()), inverted.getRow(0, null))
    }

}
