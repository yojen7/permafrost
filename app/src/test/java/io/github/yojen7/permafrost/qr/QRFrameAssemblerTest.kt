package io.github.yojen7.permafrost.qr

import io.github.yojen7.permafrost.core.qr.AssembledQR
import io.github.yojen7.permafrost.core.qr.QRFrameAssembler
import io.github.yojen7.permafrost.core.qr.QRFrameAssembler.FrameResult
import io.github.yojen7.permafrost.core.qr.ur.UrEncoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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

    /** The frames shown for [data] as a UR of [type], on a loop. */
    private fun urFrames(type: String, data: ByteArray): Sequence<String> {
        val frames = UrEncoder.encode(type, data, maxFragmentLen = 120, minFragmentLen = 10)
        return generateSequence(0) { it + 1 }.map { frames[it % frames.size] }
    }

    @Test
    fun plainTextCompletesOnFirstFrame() {
        val result = QRFrameAssembler().receive("bc1qexample")

        assertEquals("bc1qexample", (result as FrameResult.Complete).payload.asText().text)
    }

    @Test
    fun framesAfterCompletionAreIgnoredUntilReset() {
        val assembler = QRFrameAssembler()
        assertTrue(assembler.receive("first") is FrameResult.Complete)
        assertEquals(FrameResult.Ignored, assembler.receive("second"))

        assembler.reset()
        assertEquals("second", (assembler.receive("second") as FrameResult.Complete).payload.asText().text)
    }

    @Test
    fun singlePartUrOfAnyTypeCompletesImmediately() {
        val encoded = UrEncoder.encode("bytes", byteArrayOf(1, 2, 3), 120, 10).single()
        val assembler = QRFrameAssembler()

        val ur = (assembler.receive(encoded.uppercase()) as FrameResult.Complete).payload.asUr()
        assertEquals("bytes", ur.ur.type)
        assertArrayEquals(byteArrayOf(1, 2, 3), ur.ur.bytes())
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
        assertArrayEquals(payload, completed.asUr().ur.bytes())
    }

    @Test
    fun malformedFirstUrFrameDoesNotLockTheTransport() {
        val assembler = QRFrameAssembler()
        assertEquals(FrameResult.Ignored, assembler.receive("ur:bytes/not-bytewords!"))

        // Not locked into UR mode: a plain QR is still a scan of its own
        val result = assembler.receive("plain text")
        assertEquals("plain text", (result as FrameResult.Complete).payload.asText().text)
    }

    /**
     * A fountain decoder is sized by the part count the first frame declares, so without a limit
     * one `ur:bytes/1-2000000000/…` frame could exhaust memory. A frame declaring more than 10,000
     * parts fails the scan before its part is read.
     */
    @Test
    fun urDeclaringMoreThanTenThousandPartsIsRefused() {
        // 100,000 bytes in fragments of at most 10 bytes: 10,001 parts
        val first = UrEncoder.encode("bytes", ByteArray(100_000), maxFragmentLen = 10, minFragmentLen = 1).first()
        assertTrue(first, first.startsWith("ur:bytes/1-10001/"))

        assertEquals(FrameResult.Failed("This animated QR code is larger than any transaction Permafrost signs, so it stopped reading it."), QRFrameAssembler().receive(first))
    }
}
