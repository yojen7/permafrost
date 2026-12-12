/*
 * Copyright 2008 ZXing authors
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

// Changed for Permafrost (yojen7, 2026): converted from ZXing 3.5.4's QRCodeWriterTestCase.java
// to Kotlin, line for line, because this build compiles Java tests against android.jar, which
// has no java.awt or javax.imageio. Then trimmed with the writer: no format or hints (the
// defaults, L and a quiet zone of 4, are passed), and no golden-image test, since byte mode now
// always carries the UTF-8 ECI the golden image lacks (QrEncoderIdentityTest covers the app's).

package com.google.zxing.qrcode

import com.google.zxing.WriterException
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.ByteMatrix
import com.google.zxing.qrcode.encoder.QRCode
import org.junit.Assert
import org.junit.Test

/**
 * @author satorux@google.com (Satoru Takabayashi) - creator
 * @author dswitkin@google.com (Daniel Switkin) - ported and expanded from C++
 */
class QRCodeWriterTestCase : Assert() {

    @Test
    @Throws(WriterException::class)
    fun testQRCodeWriter() {
        // The QR should be multiplied up to fit, with extra padding if necessary
        val bigEnough = 256
        val writer = QRCodeWriter()
        var matrix = writer.encode("http://www.google.com/", bigEnough,
            bigEnough, ErrorCorrectionLevel.L, 4)
        assertNotNull(matrix)
        assertEquals(bigEnough.toLong(), matrix.width.toLong())
        assertEquals(bigEnough.toLong(), matrix.height.toLong())

        // The QR will not fit in this size, so the matrix should come back bigger
        val tooSmall = 20
        matrix = writer.encode("http://www.google.com/", tooSmall,
            tooSmall, ErrorCorrectionLevel.L, 4)
        assertNotNull(matrix)
        assertTrue(tooSmall < matrix.width)
        assertTrue(tooSmall < matrix.height)

        // We should also be able to handle non-square requests by padding them
        val strangeWidth = 500
        val strangeHeight = 100
        matrix = writer.encode("http://www.google.com/", strangeWidth,
            strangeHeight, ErrorCorrectionLevel.L, 4)
        assertNotNull(matrix)
        assertEquals(strangeWidth.toLong(), matrix.width.toLong())
        assertEquals(strangeHeight.toLong(), matrix.height.toLong())
    }

    @Test
    fun renderResultScalesNothing() {
        val expectedSize = 33           // Original Size (25) + quietZone
        val matrix = ByteMatrix(25, 25)    // QR Version 2! It's all white
                                           // but it doesn't matter here

        val code = QRCode()
        code.matrix = matrix

        // Test:
        val result = QRCodeWriter.renderResult(code, -1, -1, 4)

        assertNotNull(result)
        assertEquals(result.height.toLong(), expectedSize.toLong())
        assertEquals(result.width.toLong(), expectedSize.toLong())
    }

    @Test
    fun renderResultScalesWhenRequired() {
        val expectedSize = 66
        val matrix = ByteMatrix(25, 25)    // QR Version 2! It's all white
                                           // but it doesn't matter here

        val code = QRCode()
        code.matrix = matrix

        // Test:
        val result = QRCodeWriter.renderResult(code, 66, 66, 4)

        assertNotNull(result)
        assertEquals(result.height.toLong(), expectedSize.toLong())
        assertEquals(result.width.toLong(), expectedSize.toLong())
    }

    @Test(expected = NullPointerException::class)
    fun renderResultThrowsExIfCcodeIsNull() {
        QRCodeWriter.renderResult(null, 0, 0, 0)
    }

    @Test(expected = IllegalStateException::class)
    fun renderResultThrowsExIfCodeIsIncomplete() {
        QRCodeWriter.renderResult(QRCode(), 0, 0, 0)
    }
}
