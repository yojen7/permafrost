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
// has no java.awt or javax.imageio.

package com.google.zxing.qrcode

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.Writer
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.ByteMatrix
import com.google.zxing.qrcode.encoder.QRCode
import org.junit.Assert
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.EnumMap
import javax.imageio.ImageIO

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
        val writer: Writer = QRCodeWriter()
        var matrix = writer.encode("http://www.google.com/", BarcodeFormat.QR_CODE, bigEnough,
            bigEnough, null)
        assertNotNull(matrix)
        assertEquals(bigEnough.toLong(), matrix.width.toLong())
        assertEquals(bigEnough.toLong(), matrix.height.toLong())

        // The QR will not fit in this size, so the matrix should come back bigger
        val tooSmall = 20
        matrix = writer.encode("http://www.google.com/", BarcodeFormat.QR_CODE, tooSmall,
            tooSmall, null)
        assertNotNull(matrix)
        assertTrue(tooSmall < matrix.width)
        assertTrue(tooSmall < matrix.height)

        // We should also be able to handle non-square requests by padding them
        val strangeWidth = 500
        val strangeHeight = 100
        matrix = writer.encode("http://www.google.com/", BarcodeFormat.QR_CODE, strangeWidth,
            strangeHeight, null)
        assertNotNull(matrix)
        assertEquals(strangeWidth.toLong(), matrix.width.toLong())
        assertEquals(strangeHeight.toLong(), matrix.height.toLong())
    }

    // Golden images are generated with "qrcode_sample.cc". The images are checked with both eye balls
    // and cell phones. We expect pixel-perfect results, because the error correction level is known,
    // and the pixel dimensions matches exactly.
    @Test
    @Throws(Exception::class)
    fun testRegressionTest() {
        compareToGoldenFile("http://www.google.com/", ErrorCorrectionLevel.M, 99,
            "renderer-test-01.png")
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

    private companion object {

        val BASE_IMAGE_PATH: Path = Paths.get("src/test/resources/golden/qrcode/")

        @Throws(IOException::class)
        fun loadImage(fileName: String): BufferedImage {
            var file = BASE_IMAGE_PATH.resolve(fileName)
            if (!Files.exists(file)) {
                // try starting with 'core' since the test base is often given as the project root
                file = Paths.get("core/").resolve(BASE_IMAGE_PATH).resolve(fileName)
            }
            assertTrue("Please download and install test images, and run from the 'core' directory", Files.exists(file))
            return ImageIO.read(file.toFile())
        }

        // In case the golden images are not monochromatic, convert the RGB values to greyscale.
        fun createMatrixFromImage(image: BufferedImage): BitMatrix {
            val width = image.width
            val height = image.height
            val pixels = IntArray(width * height)
            image.getRGB(0, 0, width, height, pixels, 0, width)

            val matrix = BitMatrix(width, height)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val pixel = pixels[y * width + x]
                    val luminance = (306 * ((pixel shr 16) and 0xFF) +
                        601 * ((pixel shr 8) and 0xFF) +
                        117 * (pixel and 0xFF)) shr 10
                    if (luminance <= 0x7F) {
                        matrix.set(x, y)
                    }
                }
            }
            return matrix
        }

        @Throws(WriterException::class, IOException::class)
        fun compareToGoldenFile(
            contents: String,
            ecLevel: ErrorCorrectionLevel,
            resolution: Int,
            fileName: String
        ) {

            val image = loadImage(fileName)
            assertNotNull(image)
            val goldenResult = createMatrixFromImage(image)
            assertNotNull(goldenResult)

            val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java)
            hints[EncodeHintType.ERROR_CORRECTION] = ecLevel
            val writer: Writer = QRCodeWriter()
            val generatedResult = writer.encode(contents, BarcodeFormat.QR_CODE, resolution,
                resolution, hints)

            assertEquals(resolution.toLong(), generatedResult.width.toLong())
            assertEquals(resolution.toLong(), generatedResult.height.toLong())
            assertEquals(goldenResult, generatedResult)
        }
    }
}
