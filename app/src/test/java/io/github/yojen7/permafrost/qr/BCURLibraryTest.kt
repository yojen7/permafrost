package io.github.yojen7.permafrost.qr

import io.github.yojen7.permafrost.core.qr.ur.Ur
import io.github.yojen7.permafrost.core.qr.ur.UrDecoder
import io.github.yojen7.permafrost.core.qr.ur.UrEncoder
import org.junit.Assert.*
import org.junit.Test

/** Permafrost's BC-UR code (core/qr/ur) as the app uses it: UrEncoder out, UrDecoder in. */
class BCURLibraryTest {

    companion object {
        val PSBT_MAGIC = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte())
        val smallData = ByteArray(50) { (it + 1).toByte() }
        val samplePsbtBytes = PSBT_MAGIC + ByteArray(200) { it.toByte() }
        val largeData = ByteArray(5000) { (it % 256).toByte() }
    }

    /** [data] as one single-part UR of [type]. */
    private fun single(data: ByteArray, type: String): String = UrEncoder.encode(type, data, 1000, 10).single()

    /** What [frames] decode to, in order. */
    private fun decode(frames: List<String>): Ur {
        val decoder = UrDecoder()
        for (frame in frames) {
            val result = decoder.receive(frame)
            if (result is UrDecoder.Result.Complete) return result.ur
        }
        throw AssertionError("the frames never completed")
    }

    @Test
    fun testFromBytesWithCryptoPsbtType() {
        val ur = decode(listOf(single(samplePsbtBytes, "crypto-psbt")))
        assertEquals("crypto-psbt", ur.type)
        assertTrue(ur.cbor.isNotEmpty())
    }

    @Test
    fun testFromBytesWithPsbtType() {
        assertEquals("psbt", decode(listOf(single(samplePsbtBytes, "psbt"))).type)
    }

    @Test
    fun testFromBytesToBytesRoundtrip() {
        assertArrayEquals(samplePsbtBytes, decode(listOf(single(samplePsbtBytes, "crypto-psbt"))).bytes())
    }

    @Test
    fun testSinglePartEncodeDecodeRoundtrip() {
        assertArrayEquals(smallData, decode(listOf(single(smallData, "bytes"))).bytes())
    }

    @Test
    fun testSinglePartURStringFormat() {
        val encoded = single(smallData, "bytes")
        assertTrue("UR string should start with ur:bytes/, got: $encoded", encoded.startsWith("ur:bytes/"))
    }

    @Test
    fun testSinglePartCryptoPsbtFormat() {
        val small = PSBT_MAGIC + ByteArray(20) { it.toByte() }
        val encoded = single(small, "crypto-psbt")
        assertTrue("Should start with ur:crypto-psbt/, got: $encoded", encoded.startsWith("ur:crypto-psbt/"))
    }

    @Test
    fun testUREncoderSinglePart() {
        val frames = UrEncoder.encode("bytes", smallData, 1000, 10)
        assertEquals(1, frames.size)
        assertTrue(frames[0].startsWith("ur:bytes/"))
    }

    @Test
    fun testUREncoderMultiPart() {
        val data = ByteArray(256) { (it % 256).toByte() }
        val parts = UrEncoder.encode("bytes", data, 30, 10)
        assertTrue("seqLen should be > 1, got ${parts.size}", parts.size > 1)
        // All parts should have type and sequence info
        parts.forEachIndexed { i, part ->
            assertTrue("Multi-part should start with ur:bytes/${i + 1}-${parts.size}/, got: $part", part.startsWith("ur:bytes/${i + 1}-${parts.size}/"))
        }
    }

    @Test
    fun testURDecoderSinglePart() {
        val result = UrDecoder().receive(single(smallData, "bytes"))
        assertArrayEquals(smallData, (result as UrDecoder.Result.Complete).ur.bytes())
    }

    @Test
    fun testURDecoderMultiPartFountainCodes() {
        val frames = UrEncoder.encode("bytes", largeData, 100, 10)
        assertArrayEquals(largeData, decode(frames).bytes())
    }

    @Test
    fun testURDecoderProgressTracking() {
        val frames = UrEncoder.encode("bytes", largeData, 100, 10)
        val decoder = UrDecoder()

        // Feed first part
        decoder.receive(frames[0])
        assertTrue("Expected part count should be > 0", decoder.partCount > 0)

        // Feed a few more parts
        frames.subList(1, 4).forEach { decoder.receive(it) }
        assertTrue("Progress should be > 0 after parts", decoder.percent > 0)
    }

    @Test
    fun testURDecoderDuplicatePartHandling() {
        val frames = UrEncoder.encode("bytes", largeData, 100, 10)
        val decoder = UrDecoder()

        decoder.receive(frames[0])
        val afterFirst = decoder.percent

        // Feed same part again
        assertEquals(UrDecoder.Result.Taken, decoder.receive(frames[0]))
        assertEquals("Duplicate part should not add progress", afterFirst, decoder.percent)
    }

    @Test
    fun testInvalidURIsNotAccepted() {
        assertEquals(UrDecoder.Result.Ignored, UrDecoder().receive("not-a-ur-string"))
    }
}
