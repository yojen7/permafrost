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

// Changed for Permafrost (yojen7, 2026): converted from ZXing 3.5.4's
// AbstractBlackBoxTestCase.java to Kotlin, line for line, because this build compiles Java
// tests against android.jar, which has no java.awt or javax.imageio; Kotlin tests see the JDK.

package com.google.zxing.common

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.BufferedImageLuminanceSource
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.Reader
import com.google.zxing.ReaderException
import com.google.zxing.Result
import com.google.zxing.ResultMetadataType
import org.junit.Assert
import org.junit.Test
import java.awt.geom.AffineTransform
import java.awt.image.AffineTransformOp
import java.awt.image.BufferedImage
import java.awt.image.BufferedImageOp
import java.io.IOException
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.EnumMap
import java.util.Properties
import java.util.logging.Logger
import javax.imageio.ImageIO
import kotlin.math.ceil

/**
 * @author Sean Owen
 * @author dswitkin@google.com (Daniel Switkin)
 */
abstract class AbstractBlackBoxTestCase protected constructor(
    testBasePathSuffix: String,
    private val barcodeReader: Reader,
    private val expectedFormat: BarcodeFormat
) : Assert() {

    private val testBase: Path = buildTestBase(testBasePathSuffix)
    private val testResults = ArrayList<TestResult>()
    private val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)

    init {
        System.setProperty("java.util.logging.SimpleFormatter.format", "%4\$s: %5\$s%6\$s%n")
    }

    protected fun getTestBase(): Path = testBase

    protected fun addTest(mustPassCount: Int, tryHarderCount: Int, rotation: Float) {
        addTest(mustPassCount, tryHarderCount, 0, 0, rotation)
    }

    protected fun addHint(hint: DecodeHintType) {
        hints[hint] = java.lang.Boolean.TRUE
    }

    /**
     * Adds a new test for the current directory of images.
     *
     * @param mustPassCount The number of images which must decode for the test to pass.
     * @param tryHarderCount The number of images which must pass using the try harder flag.
     * @param maxMisreads Maximum number of images which can fail due to successfully reading the wrong contents
     * @param maxTryHarderMisreads Maximum number of images which can fail due to successfully
     *                             reading the wrong contents using the try harder flag
     * @param rotation The rotation in degrees clockwise to use for this test.
     */
    protected fun addTest(
        mustPassCount: Int,
        tryHarderCount: Int,
        maxMisreads: Int,
        maxTryHarderMisreads: Int,
        rotation: Float
    ) {
        testResults.add(TestResult(mustPassCount, tryHarderCount, maxMisreads, maxTryHarderMisreads, rotation))
    }

    @Throws(IOException::class)
    protected fun getImageFiles(): List<Path> {
        assertTrue("Please download and install test images, and run from the 'core' directory", Files.exists(testBase))
        val paths = ArrayList<Path>()
        Files.newDirectoryStream(testBase, "*.{jpg,jpeg,gif,png,JPG,JPEG,GIF,PNG}").use { pathIt ->
            for (path in pathIt) {
                paths.add(path)
            }
        }
        return paths
    }

    fun getReader(): Reader = barcodeReader

    @Test
    @Throws(IOException::class)
    fun testBlackBox() {
        assertFalse(testResults.isEmpty())

        val imageFiles = getImageFiles()
        val testCount = testResults.size

        val passedCounts = IntArray(testCount)
        val misreadCounts = IntArray(testCount)
        val tryHarderCounts = IntArray(testCount)
        val tryHarderMisreadCounts = IntArray(testCount)

        for (testImage in imageFiles) {
            log.info(String.format("Starting %s", testImage))

            val image = ImageIO.read(testImage.toFile())

            val testImageFileName = testImage.fileName.toString()
            val fileBaseName = testImageFileName.substring(0, testImageFileName.indexOf('.'))
            var expectedTextFile = testBase.resolve("$fileBaseName.txt")
            val expectedText: String
            if (Files.exists(expectedTextFile)) {
                expectedText = readFileAsString(expectedTextFile, StandardCharsets.UTF_8)
            } else {
                expectedTextFile = testBase.resolve("$fileBaseName.bin")
                assertTrue(Files.exists(expectedTextFile))
                expectedText = readFileAsString(expectedTextFile, StandardCharsets.ISO_8859_1)
            }

            val expectedMetadataFile = testBase.resolve("$fileBaseName.metadata.txt")
            val expectedMetadata = Properties()
            if (Files.exists(expectedMetadataFile)) {
                Files.newBufferedReader(expectedMetadataFile, StandardCharsets.UTF_8).use { reader ->
                    expectedMetadata.load(reader)
                }
                correctInteger(expectedMetadata, ResultMetadataType.ERRORS_CORRECTED)
                correctInteger(expectedMetadata, ResultMetadataType.ERASURES_CORRECTED)
            }

            for (x in 0 until testCount) {
                val rotation = testResults[x].rotation
                val rotatedImage = rotateImage(image, rotation)
                val source: LuminanceSource = BufferedImageLuminanceSource(rotatedImage)
                val bitmap = BinaryBitmap(HybridBinarizer(source))
                try {
                    if (decode(bitmap, rotation, expectedText, expectedMetadata, false)) {
                        passedCounts[x]++
                    } else {
                        misreadCounts[x]++
                    }
                } catch (ignored: ReaderException) {
                    log.fine(String.format("could not read at rotation %f", rotation))
                }
                try {
                    if (decode(bitmap, rotation, expectedText, expectedMetadata, true)) {
                        tryHarderCounts[x]++
                    } else {
                        tryHarderMisreadCounts[x]++
                    }
                } catch (ignored: ReaderException) {
                    log.fine(String.format("could not read at rotation %f w/TH", rotation))
                }
            }
        }

        // Print the results of all tests first
        var totalFound = 0
        var totalMustPass = 0
        var totalMisread = 0
        var totalMaxMisread = 0

        for (x in testResults.indices) {
            val testResult = testResults[x]
            log.info(String.format("Rotation %d degrees:", testResult.rotation.toInt()))
            log.info(String.format(" %d of %d images passed (%d required)",
                passedCounts[x], imageFiles.size, testResult.mustPassCount))
            var failed = imageFiles.size - passedCounts[x]
            log.info(String.format(" %d failed due to misreads, %d not detected",
                misreadCounts[x], failed - misreadCounts[x]))
            log.info(String.format(" %d of %d images passed with try harder (%d required)",
                tryHarderCounts[x], imageFiles.size, testResult.tryHarderCount))
            failed = imageFiles.size - tryHarderCounts[x]
            log.info(String.format(" %d failed due to misreads, %d not detected",
                tryHarderMisreadCounts[x], failed - tryHarderMisreadCounts[x]))
            totalFound += passedCounts[x] + tryHarderCounts[x]
            totalMustPass += testResult.mustPassCount + testResult.tryHarderCount
            totalMisread += misreadCounts[x] + tryHarderMisreadCounts[x]
            totalMaxMisread += testResult.maxMisreads + testResult.maxTryHarderMisreads
        }

        val totalTests = imageFiles.size * testCount * 2
        log.info(String.format("Decoded %d images out of %d (%d%%, %d required)",
            totalFound, totalTests, totalFound * 100 / totalTests, totalMustPass))
        if (totalFound > totalMustPass) {
            log.warning(String.format("+++ Test too lax by %d images", totalFound - totalMustPass))
        } else if (totalFound < totalMustPass) {
            log.warning(String.format("--- Test failed by %d images", totalMustPass - totalFound))
        }

        if (totalMisread < totalMaxMisread) {
            log.warning(String.format("+++ Test expects too many misreads by %d images", totalMaxMisread - totalMisread))
        } else if (totalMisread > totalMaxMisread) {
            log.warning(String.format("--- Test had too many misreads by %d images", totalMisread - totalMaxMisread))
        }

        // Then run through again and assert if any failed
        for (x in 0 until testCount) {
            val testResult = testResults[x]
            var label = "Rotation " + testResult.rotation + " degrees: Too many images failed"
            assertTrue(label,
                passedCounts[x] >= testResult.mustPassCount)
            assertTrue("Try harder, $label",
                tryHarderCounts[x] >= testResult.tryHarderCount)
            label = "Rotation " + testResult.rotation + " degrees: Too many images misread"
            assertTrue(label,
                misreadCounts[x] <= testResult.maxMisreads)
            assertTrue("Try harder, $label",
                tryHarderMisreadCounts[x] <= testResult.maxTryHarderMisreads)
        }
    }

    @Throws(ReaderException::class)
    private fun decode(
        source: BinaryBitmap,
        rotation: Float,
        expectedText: String,
        expectedMetadata: Map<*, *>,
        tryHarder: Boolean
    ): Boolean {

        val suffix = String.format(" (%srotation: %d)", if (tryHarder) "try harder, " else "", rotation.toInt())

        val hints = this.hints.clone()
        if (tryHarder) {
            hints[DecodeHintType.TRY_HARDER] = java.lang.Boolean.TRUE
        }

        // Try in 'pure' mode mostly to exercise PURE_BARCODE code paths for exceptions;
        // not expected to pass, generally
        var result: Result? = null
        try {
            val pureHints = EnumMap(hints)
            pureHints[DecodeHintType.PURE_BARCODE] = java.lang.Boolean.TRUE
            result = barcodeReader.decode(source, pureHints)
        } catch (re: ReaderException) {
            // continue
        }

        if (result == null) {
            result = barcodeReader.decode(source, hints)
        }

        if (expectedFormat != result!!.barcodeFormat) {
            log.info(String.format("Format mismatch: expected '%s' but got '%s'%s",
                expectedFormat, result.barcodeFormat, suffix))
            return false
        }

        val resultText = result.text
        if (expectedText != resultText) {
            log.info(String.format("Content mismatch: expected '%s' but got '%s'%s",
                expectedText, resultText, suffix))
            return false
        }

        val resultMetadata = result.resultMetadata
        for ((key1, value) in expectedMetadata) {
            val key = ResultMetadataType.valueOf(key1.toString())
            val actualValue = resultMetadata?.get(key)
            if (value != actualValue) {
                log.info(String.format("Metadata mismatch for key '%s': expected '%s' but got '%s'",
                    key, value, actualValue))
                return false
            }
        }

        return true
    }

    companion object {

        private val log: Logger = Logger.getLogger(AbstractBlackBoxTestCase::class.java.simpleName)

        @JvmStatic
        fun buildTestBase(testBasePathSuffix: String): Path {
            // A little workaround to prevent aggravation in my IDE
            var testBase = Paths.get(testBasePathSuffix)
            if (!Files.exists(testBase)) {
                // try starting with 'core' since the test base is often given as the project root
                testBase = Paths.get("core").resolve(testBasePathSuffix)
            }
            return testBase
        }

        private fun correctInteger(metadata: Properties, key: ResultMetadataType) {
            val skey = key.toString()
            if (metadata.containsKey(skey)) {
                val sval = metadata.getProperty(skey)
                val ival = Integer.parseInt(sval)
                metadata[skey] = ival
            }
        }

        @JvmStatic
        @Throws(IOException::class)
        fun readFileAsString(file: Path, charset: Charset): String {
            val stringContents = String(Files.readAllBytes(file), charset)
            if (stringContents.endsWith("\n")) {
                log.info("String contents of file $file end with a newline. " +
                    "This may not be intended and cause a test failure")
            }
            return stringContents
        }

        @JvmStatic
        fun rotateImage(original: BufferedImage, degrees: Float): BufferedImage {
            var image = original
            if (degrees == 0.0f) {
                return image
            }

            when (image.type) {
                BufferedImage.TYPE_BYTE_INDEXED, BufferedImage.TYPE_BYTE_BINARY -> {
                    val argb = BufferedImage(image.width,
                        image.height,
                        BufferedImage.TYPE_INT_ARGB)
                    val g = argb.createGraphics()
                    g.drawImage(image, 0, 0, null)
                    g.dispose()
                    image = argb
                }
            }

            val radians = Math.toRadians(degrees.toDouble())

            // Transform simply to find out the new bounding box (don't actually run the image through it)
            var at = AffineTransform()
            at.rotate(radians, image.width / 2.0, image.height / 2.0)
            var op: BufferedImageOp = AffineTransformOp(at, AffineTransformOp.TYPE_BICUBIC)

            val r = op.getBounds2D(image)
            val width = ceil(r.width).toInt()
            val height = ceil(r.height).toInt()

            // Real transform, now that we know the size of the new image and how to translate after we rotate
            // to keep it centered
            at = AffineTransform()
            at.rotate(radians, width / 2.0, height / 2.0)
            at.translate((width - image.width) / 2.0,
                (height - image.height) / 2.0)
            op = AffineTransformOp(at, AffineTransformOp.TYPE_BICUBIC)

            return op.filter(image, BufferedImage(width, height, image.type))
        }
    }
}
