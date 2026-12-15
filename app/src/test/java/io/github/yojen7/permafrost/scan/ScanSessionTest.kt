package io.github.yojen7.permafrost.scan

import io.github.yojen7.permafrost.core.qr.UrTestFrames
import io.github.yojen7.permafrost.core.qr.ur.UrEncoder
import io.github.yojen7.permafrost.domain.service.scan.InvalidKind
import io.github.yojen7.permafrost.domain.service.scan.ScanSession
import io.github.yojen7.permafrost.domain.service.scan.ScanSession.Update
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The scanner behind Sign PSBT: frames in, classified scans out, ready for the next scan. */
class ScanSessionTest {

    private val session = ScanSession()

    private fun receive(text: String): Update = session.receive(text)

    private fun complete(text: String): ScannedPayload {
        val update = receive(text)
        assertTrue("expected a finished scan, got $update", update is Update.Complete)
        return (update as Update.Complete).payload
    }

    /** Bytes that start like a PSBT, enough of them to need several UR parts. */
    private val psbtLikeBytes = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()) +
        ByteArray(2_000).also { Random(7).nextBytes(it) }

    private val notAPsbt = ScannedPayload.Invalid(InvalidKind.NOT_A_PSBT, "This QR code doesn't hold a transaction to sign.")

    @Test
    fun aPlainQrIsClassified() {
        assertEquals(notAPsbt, complete("  hello world \n"))
    }

    @Test
    fun anAnimatedQrReportsProgressThenItsPayload() {
        val frames = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10).iterator()
        val first = receive(frames.next())
        assertTrue("$first", first is Update.Progress)
        assertTrue((first as Update.Progress).label.endsWith("% BC-UR"))

        var update: Update = first
        while (update !is Update.Complete && frames.hasNext()) {
            update = receive(frames.next())
        }
        val payload = (update as Update.Complete).payload
        // The bytes join, and then are read as a PSBT (these random ones can't be)
        assertTrue("$payload", payload is ScannedPayload.Invalid && payload.kind == InvalidKind.PSBT)
    }

    @Test
    fun theNextFrameAfterAScanStartsANewOne() {
        assertEquals(notAPsbt, complete("first"))
        assertEquals(notAPsbt, complete("second"))
    }

    @Test
    fun resetForgetsThePartsReceivedSoFar() {
        val frames = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10)
        assertTrue(receive(frames[0]) is Update.Progress)
        session.reset()

        assertEquals(notAPsbt, complete("plain"))
    }

    @Test
    fun aDamagedPsbtInABase64QrIsReportedAsOne() {
        // Not a readable PSBT, only its magic: it is reported as a damaged PSBT, not as no PSBT
        val payload = complete(Base64.getEncoder().encodeToString(psbtLikeBytes.copyOf(40)))
        assertTrue("$payload", payload is ScannedPayload.Invalid && payload.kind == InvalidKind.PSBT)
    }

    /**
     * bcur-kotlin's general CBOR parser recursed once per nesting level, with no limit, so deeply
     * nested CBOR overflowed the stack, and the StackOverflowError ended the camera's frame loop,
     * crashing the app. Only PSBT UR types are decoded now, as exactly one byte string, without
     * recursion: 200,000 nested arrays are no byte string, so an unreadable scan, and the scanner
     * keeps working.
     */
    @Test
    fun aUrThatCantBeDecodedIsAnUnreadableScanNotACrash() {
        val nested = ByteArray(200_000) { 0x81.toByte() } + byteArrayOf(0x00)  // [[[ … [0] … ]]]

        val payload = complete(UrTestFrames.single("crypto-psbt", nested))

        assertTrue("$payload", payload is ScannedPayload.Invalid)
        assertEquals(notAPsbt, complete("plain"))
    }

    @Test
    fun invalidateDoesNotWaitForDecodeInProgressAndDropsItsFrames() {
        val frames = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val slow = ScanSession(onDecode = {
            entered.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
        })
        val gen1 = slow.invalidate()
        var bgUpdate: Update? = null
        val decoder = thread(name = "qr-decode") {
            bgUpdate = slow.receive(frames[0], gen1)
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        // Main thread stops the scan while receive holds the monitor: invalidate must return at once
        val gen2 = slow.invalidate()
        assertTrue(gen2 > gen1)
        release.countDown()
        decoder.join(5_000)

        assertEquals(Update.Ignored, bgUpdate)
        // A queued frame from the old generation arriving after invalidate is ignored and keeps nothing
        assertEquals(Update.Ignored, slow.receive(frames[1], gen1))
        // A plain QR in the new generation completes cleanly (no leftover UR decoder from gen1)
        assertEquals(notAPsbt, (slow.receive("plain", gen2) as Update.Complete).payload)

        // An idle partial scan is dropped by clearStale()
        val idle = ScanSession()
        val oldGen = idle.invalidate()
        assertTrue(idle.receive(frames[0], oldGen) is Update.Progress)
        idle.invalidate()
        idle.clearStale()
        val freshGen = idle.invalidate()
        assertEquals(notAPsbt, (idle.receive("plain", freshGen) as Update.Complete).payload)
    }

    @Test
    fun clearStaleDoesNotDisturbANewerActiveGeneration() {
        val frames = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10)
        val g1 = session.invalidate()
        assertTrue(session.receive(frames[0], g1) is Update.Progress)
        // Stopped, then restarted before the background clearStale runs
        session.invalidate()
        val g2 = session.invalidate()
        assertTrue(session.receive(frames[0], g2) is Update.Progress)
        session.clearStale()
        // The animated scan of g2 must still be active (a stray plain QR is ignored mid-animation)
        assertEquals(Update.Ignored, session.receive("stray", g2))
    }

    @Test
    fun receiveCatchReturnsIgnoredWhenGenerationMovedAndUnreadableOtherwise() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var releaseTimedOut = false
        val throwingStale = ScanSession(onDecode = {
            entered.countDown()
            if (!release.await(5, TimeUnit.SECONDS)) releaseTimedOut = true
            throw RuntimeException("decode boom")
        })
        val gen1 = throwingStale.invalidate()
        var bgUpdate: Update? = null
        val decoder = thread(name = "qr-decode-throw") {
            bgUpdate = throwingStale.receive("plain", gen1)
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        val gen2 = throwingStale.invalidate()
        release.countDown()
        decoder.join(5_000)
        assertTrue(!decoder.isAlive && !releaseTimedOut)
        assertEquals("a throw after invalidate must be Ignored, not Complete(Invalid)", Update.Ignored, bgUpdate)
        assertTrue(gen2 > gen1)

        // Positive control: a throw in the current generation still reports an unreadable scan
        val throwingCurrent = ScanSession(onDecode = { throw RuntimeException("decode boom") })
        val currentGen = throwingCurrent.invalidate()
        val update = throwingCurrent.receive("plain", currentGen)
        assertTrue("expected Complete(Invalid), got $update", update is Update.Complete)
        val payload = (update as Update.Complete).payload
        assertEquals(ScannedPayload.Invalid(InvalidKind.UNREADABLE, "This QR code couldn't be read."), payload)
    }
}
