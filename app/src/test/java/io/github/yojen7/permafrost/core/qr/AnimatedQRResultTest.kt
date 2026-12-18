package io.github.yojen7.permafrost.core.qr

import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.core.qr.zxing.common.ErrorCorrectionLevel
import io.github.yojen7.permafrost.core.qr.zxing.encoder.QrEncoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.Random

/**
 * Verifies F-007 / R-024: signed PSBT animations retain only lightweight UR texts and a bounded
 * module-matrix cache rather than pre-rendering and retaining a 768x768 Bitmap per frame, while
 * preserving exact UR frame strings, QR module matrices, and playback delay rules.
 */
class AnimatedQRResultTest {

    @Test
    fun longAnimationRetainsBoundedCacheInsteadOfEveryFrame() {
        // ~60 KB PSBT produces >600 frames at LOW density; previously >675 MiB of 768x768 bitmaps.
        val largePsbt = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()) +
            ByteArray(60_000).also { Random(20261216L).nextBytes(it) }
        val encoded = Base64.getEncoder().encodeToString(largePsbt)

        val result = PSBTQREncoder.generateSmartPSBTQR(encoded, density = QRDensity.LOW)
        assertNotNull(result)
        result!!

        assertTrue("expected hundreds of frames, got ${result.totalParts}", result.totalParts >= 600)
        assertTrue(result.isAnimated)
        assertEquals(600L, result.recommendedFrameDelayMs)
        assertEquals("only frame 0 should be warmed initially", 1, cachedFrameCount(result))
        assertNotNull(result.cachedModules(0))
        assertNull(result.cachedModules(result.totalParts - 1))

        // Step across 50 frames (including wrap-around and end) and assert cache never exceeds bound.
        val sampleIndexes = (0 until 40).toList() + listOf(
            result.totalParts / 2,
            result.totalParts - 2,
            result.totalParts - 1,
            0,
            1,
        )
        for (idx in sampleIndexes) {
            val modules = result.modules(idx)
            assertNotNull("frame $idx should encode", modules)
            assertTrue(
                "cached frame count ${cachedFrameCount(result)} exceeded bound ${AnimatedQRResult.MAX_CACHED_FRAMES}",
                cachedFrameCount(result) <= AnimatedQRResult.MAX_CACHED_FRAMES,
            )
        }
        assertEquals(AnimatedQRResult.MAX_CACHED_FRAMES, cachedFrameCount(result))

        result.clearCache()
        assertEquals(0, cachedFrameCount(result))
        assertNull(result.cachedModules(0))
        assertNull(result.modules(-1))
        assertNull(result.modules(result.totalParts))
    }

    @Test
    fun framesAndModulesMatchUrFramesAndQrEncoderExactly() {
        val kat06B64 = KatKit.case("kat-06").signedPsbt!!
        val kat06Bytes = Base64.getDecoder().decode(kat06B64)

        for (density in QRDensity.entries) {
            val expectedFrames = PSBTQREncoder.urFrames(kat06Bytes, density)
            val result = PSBTQREncoder.generateSmartPSBTQR(kat06B64, density = density)
            assertNotNull("density $density", result)
            result!!

            assertEquals(expectedFrames, result.frameTexts)
            assertEquals(expectedFrames.size, result.totalParts)
            assertEquals(expectedFrames.size > 1, result.isAnimated)
            assertEquals(if (expectedFrames.size > 5) 600L else 500L, result.recommendedFrameDelayMs)

            expectedFrames.forEachIndexed { index, text ->
                val actual = result.modules(index)!!
                val expected = QrEncoder.encode(text, ErrorCorrectionLevel.M)
                assertEquals("size for $density #$index", expected.size, actual.size)
                for (y in expected.indices) {
                    assertArrayEquals("row $y for $density #$index", expected[y], actual[y])
                }
                assertTrue(cachedFrameCount(result) <= AnimatedQRResult.MAX_CACHED_FRAMES)
            }
        }
    }

    @Test
    fun singleFrameAndFiveSixFrameDelayBoundaryArePreserved() {
        val smallPsbt = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()) + ByteArray(40) { it.toByte() }
        val single = PSBTQREncoder.generateSmartPSBTQR(
            Base64.getEncoder().encodeToString(smallPsbt),
            density = QRDensity.HIGH,
        )!!
        assertEquals(1, single.totalParts)
        assertFalse(single.isAnimated)
        assertEquals(500L, single.recommendedFrameDelayMs)

        val five = AnimatedQRResult(List(5) { "UR:BYTES/${it + 1}-5/AA" })
        assertTrue(five.isAnimated)
        assertEquals(500L, five.recommendedFrameDelayMs)

        val six = AnimatedQRResult(List(6) { "UR:BYTES/${it + 1}-6/AA" })
        assertTrue(six.isAnimated)
        assertEquals(600L, six.recommendedFrameDelayMs)
    }

    @Test
    fun invalidOrEmptyBase64ReturnsNull() {
        assertNull(PSBTQREncoder.generateSmartPSBTQR(""))
        assertNull(PSBTQREncoder.generateSmartPSBTQR("!!!not-base64!!!"))
    }

    /**
     * PSBTQREncoder checks only the last frame against QR capacity, because it is the longest.
     * Hold that invariant (Q-D3 L1): across sizes and densities no frame is longer than the last,
     * and every frame encodes whenever the last does.
     */
    @Test
    fun theLastFrameIsTheLongestAndEveryFrameEncodes() {
        for (size in listOf(60, 255, 700, 1_500, 3_000, 9_000, 20_000)) {
            val psbt = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()) +
                ByteArray(size).also { Random(size.toLong()).nextBytes(it) }
            for (density in QRDensity.entries) {
                val frames = PSBTQREncoder.urFrames(psbt, density)
                val longest = frames.maxOf { it.length }
                assertEquals("size $size, $density: last is the longest", longest, frames.last().length)
                assertTrue("size $size, $density: lengths never shrink", frames.zipWithNext().all { (a, b) -> a.length <= b.length })
                if (QRCodeGenerator.encodeModules(frames.last()) != null) {
                    frames.forEachIndexed { i, f ->
                        assertNotNull("size $size, $density: frame $i encodes", QRCodeGenerator.encodeModules(f))
                    }
                }
            }
        }
    }

    /** How many frames [result] holds encoded. */
    private fun cachedFrameCount(result: AnimatedQRResult) = (0 until result.totalParts).count { result.cachedModules(it) != null }
}
