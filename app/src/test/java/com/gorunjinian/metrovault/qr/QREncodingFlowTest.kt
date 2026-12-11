package com.gorunjinian.metrovault.qr

import com.gorunjinian.bcur.UR
import com.gorunjinian.bcur.UREncoder
import com.gorunjinian.metrovault.core.qr.AssembledQR
import com.gorunjinian.metrovault.core.qr.QRFrameAssembler
import com.gorunjinian.metrovault.core.qr.QRFrameAssembler.FrameResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round trips from the encoding Permafrost's PSBT encoder produces (PSBTQREncoder, `crypto-psbt`)
 * back through [QRFrameAssembler], the joiner the scanner uses; and `ur:psbt`, which the scanner
 * still reads.
 *
 * The encoder draws bitmaps and can't run here, so each test repeats its encoding step.
 */
class QREncodingFlowTest {

    companion object {
        private val PSBT_MAGIC = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte())
        private val smallPsbtBytes = PSBT_MAGIC + ByteArray(40) { it.toByte() }

        /** Large enough for several frames. Seeded, so the bytes are identical on every JVM. */
        private val largePsbtBytes = PSBT_MAGIC + ByteArray(3000).also { java.util.Random(20260811L).nextBytes(it) }

        // Mirrors DensitySettings from QRCodeModels.kt
        private const val UR_MAX_FRAG_MEDIUM = 250
        private const val UR_MIN_FRAG_MEDIUM = 50
    }

    /** Join [frames] as a camera would see them; fails if they never complete. */
    private fun assemble(frames: Iterable<String>): AssembledQR {
        val assembler = QRFrameAssembler()
        for (frame in frames) {
            val result = assembler.receive(frame)
            if (result is FrameResult.Complete) return result.payload
            assertTrue("unexpected failure: $result", result !is FrameResult.Failed)
        }
        throw AssertionError("the frames never completed")
    }

    /** The frames the encoders show for a UR: the first [UREncoder.seqLen] parts, on a loop. */
    private fun urFrames(ur: UR): List<String> {
        val encoder = UREncoder(ur, UR_MAX_FRAG_MEDIUM, UR_MIN_FRAG_MEDIUM, 0)
        return List(encoder.seqLen) { encoder.nextPart() }
    }

    private fun assertUr(type: String, data: ByteArray, isMultipart: Boolean) {
        val frames = urFrames(UR.fromBytes(data, type))
        assertEquals("frame count", isMultipart, frames.size > 1)
        assertTrue(frames.all { it.startsWith("ur:$type/") })

        val ur = assemble(frames + frames) as AssembledQR.Ur
        assertEquals(type, ur.ur.type)
        assertArrayEquals(data, ur.ur.toBytes())
        assertEquals(isMultipart, ur.isMultipart)
    }

    // ==================== PSBT ====================

    @Test
    fun testPsbtBCURv1SinglePartFlow() = assertUr("crypto-psbt", smallPsbtBytes, isMultipart = false)

    @Test
    fun testPsbtBCURv1MultiPartFlow() = assertUr("crypto-psbt", largePsbtBytes, isMultipart = true)

    @Test
    fun testPsbtBCURv2SinglePartFlow() = assertUr("psbt", smallPsbtBytes, isMultipart = false)

    @Test
    fun testPsbtBCURv2MultiPartFlow() = assertUr("psbt", largePsbtBytes, isMultipart = true)
}
