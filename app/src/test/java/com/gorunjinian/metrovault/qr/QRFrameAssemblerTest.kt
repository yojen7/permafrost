package com.gorunjinian.metrovault.qr

import com.gorunjinian.bcur.UR
import com.gorunjinian.bcur.UREncoder
import com.gorunjinian.metrovault.core.qr.AssembledQR
import com.gorunjinian.metrovault.core.qr.QRFrameAssembler
import com.gorunjinian.metrovault.core.qr.QRFrameAssembler.FrameResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * The scanner's transport layer: a BC-UR joins to its exact payload, frames from something else
 * are ignored rather than restarting the scan, and anything else is one plain QR.
 */
class QRFrameAssemblerTest {

    /** Large enough to need several UR frames. */
    private val payload = ByteArray(900).also { Random(42).nextBytes(it) }

    private fun AssembledQR.asText() = this as AssembledQR.Text
    private fun AssembledQR.asUr() = this as AssembledQR.Ur

    /** Feed frames until one completes; fails if none does. */
    private fun QRFrameAssembler.feedUntilComplete(frames: Sequence<String>, limit: Int = 500): AssembledQR {
        frames.take(limit).forEach { frame ->
            val result = receive(frame)
            if (result is FrameResult.Complete) return result.payload
            assertFalse("unexpected failure: $result", result is FrameResult.Failed)
        }
        throw AssertionError("no frame completed the scan within $limit frames")
    }

    private fun urFrames(type: String, data: ByteArray): Sequence<String> {
        val encoder = UREncoder(UR.fromBytes(data, type), maxFragmentLen = 120, minFragmentLen = 10)
        return generateSequence { encoder.nextPart() }
    }

    // ==================== Single frames ====================

    @Test
    fun plainTextCompletesOnFirstFrame() {
        val result = QRFrameAssembler().receive("bc1qexample")

        assertEquals("bc1qexample", (result as FrameResult.Complete).payload.asText().text)
    }

    @Test
    fun bbqrAndP1nFramesAreOnePlainQrEach() {
        // Permafrost joins neither: each frame completes as text, which the classifier refuses
        for (frame in listOf("B\$ZP0200" + "A".repeat(40), "p1/2 cHNidP8BAH", "p2/2 AAAA")) {
            val assembler = QRFrameAssembler()
            assertEquals(frame, (assembler.receive(frame) as FrameResult.Complete).payload.asText().text)
            assertFalse(assembler.isAnimated)
        }
    }

    @Test
    fun framesAfterCompletionAreIgnoredUntilReset() {
        val assembler = QRFrameAssembler()
        assertTrue(assembler.receive("first") is FrameResult.Complete)
        assertEquals(FrameResult.Ignored, assembler.receive("second"))

        assembler.reset()
        assertEquals("second", (assembler.receive("second") as FrameResult.Complete).payload.asText().text)
    }

    // ==================== BC-UR ====================

    @Test
    fun singlePartUrOfAnyTypeCompletesImmediately() {
        val encoded = UREncoder.encode(UR.fromBytes(byteArrayOf(1, 2, 3), "bytes"))
        val assembler = QRFrameAssembler()

        val ur = (assembler.receive(encoded) as FrameResult.Complete).payload.asUr()
        assertEquals("bytes", ur.ur.type)
        assertArrayEquals(byteArrayOf(1, 2, 3), ur.ur.toBytes())
        assertFalse(ur.isMultipart)
        assertFalse(assembler.isAnimated)
    }

    @Test
    fun upperCaseUrIsAccepted() {
        // QR alphanumeric mode upper-cases UR strings.
        val encoded = UREncoder.encode(UR.fromBytes(byteArrayOf(9, 8, 7), "bytes")).uppercase()
        val result = QRFrameAssembler().receive(encoded)

        assertArrayEquals(byteArrayOf(9, 8, 7), (result as FrameResult.Complete).payload.asUr().ur.toBytes())
    }

    @Test
    fun fountainCodedUrJoinsToOriginalBytes() {
        val assembler = QRFrameAssembler()
        val ur = assembler.feedUntilComplete(urFrames("crypto-psbt", payload)).asUr()

        assertEquals("crypto-psbt", ur.ur.type)
        assertArrayEquals(payload, ur.ur.toBytes())
        assertTrue(ur.isMultipart)
        assertTrue(assembler.isAnimated)
    }

    @Test
    fun urProgressStaysBelowHundredUntilComplete() {
        val assembler = QRFrameAssembler()
        val frames = urFrames("bytes", payload).iterator()

        val first = assembler.receive(frames.next())
        assertTrue("first frame of many should be progress: $first", first is FrameResult.Progress)
        assertTrue((first as FrameResult.Progress).percent in 0..99)
        assertTrue(assembler.progressLabel.endsWith("% BC-UR"))
    }

    @Test
    fun framesOfAnotherUrTypeAreIgnoredMidScan() {
        val assembler = QRFrameAssembler()
        val frames = urFrames("crypto-psbt", payload).iterator()
        assertTrue(assembler.receive(frames.next()) is FrameResult.Progress)

        val foreign = urFrames("bytes", payload).first()
        assertEquals(FrameResult.Ignored, assembler.receive(foreign))
        assertEquals(FrameResult.Ignored, assembler.receive("bc1qnotpartofthisscan"))

        // The original scan still completes.
        var completed: AssembledQR? = null
        while (completed == null) {
            val result = assembler.receive(frames.next())
            if (result is FrameResult.Complete) completed = result.payload
        }
        assertArrayEquals(payload, completed.asUr().ur.toBytes())
    }

    @Test
    fun malformedFirstUrFrameDoesNotLockTheTransport() {
        val assembler = QRFrameAssembler()
        assertEquals(FrameResult.Ignored, assembler.receive("ur:bytes/not-bytewords!"))
        assertEquals("Scanning...", assembler.progressLabel)

        val result = assembler.receive("plain text")
        assertEquals("plain text", (result as FrameResult.Complete).payload.asText().text)
    }

    // ==================== Oversized input ====================

    /**
     * bcur sizes its fountain decoder by the part count the first frame declares, with no limit: a
     * single `ur:bytes/1-2000000000/…` frame makes it build a set of two billion part indexes and run
     * out of memory, which crashes the app. A frame declaring more than 10,000 parts is refused
     * before bcur sees it.
     */
    @Test
    fun urDeclaringMoreThanTenThousandPartsIsRefused() {
        // 100,000 bytes in fragments of at most 10 bytes: 10,001 parts
        val encoder = UREncoder(UR.fromBytes(ByteArray(100_000), "bytes"), maxFragmentLen = 10, minFragmentLen = 1)
        val first = encoder.nextPart()
        assertTrue(first, first.startsWith("ur:bytes/1-10001/"))

        assertEquals(FrameResult.Failed("This BC-UR has too many parts."), QRFrameAssembler().receive(first))
    }
}
