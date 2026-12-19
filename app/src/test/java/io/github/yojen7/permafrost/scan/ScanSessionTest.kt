package io.github.yojen7.permafrost.scan

import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.core.qr.UrTestFrames
import io.github.yojen7.permafrost.core.qr.ur.UrEncoder
import io.github.yojen7.permafrost.domain.service.scan.InvalidKind
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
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

/** A frame of the generation current as it is seen, as the scanner hands it over. */
private fun ScanSession.receive(text: String): Update = receive(text, currentGeneration())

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

    private val notAPsbt = ScannedPayload.Invalid(InvalidKind.NOT_A_PSBT, ScanPayloadClassifier.NOT_A_PSBT)

    @Test
    fun aPlainQrIsClassified() {
        assertEquals(notAPsbt, complete("  hello world \n"))
    }

    @Test
    fun anAnimatedQrReportsProgressThenItsPayload() {
        val frames = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10).iterator()
        val first = receive(frames.next())
        assertTrue("$first", first is Update.Progress)
        assertTrue((first as Update.Progress).percent in 0..99)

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
    fun aNewScanForgetsThePartsReceivedSoFar() {
        val frames = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10)
        assertTrue(receive(frames[0]) is Update.Progress)
        session.invalidate()
        session.clearStale()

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
        assertEquals(ScannedPayload.Invalid(InvalidKind.UNREADABLE, ScanPayloadClassifier.UNREADABLE_QR), payload)
    }

    // ========== Stall timeout for incomplete animated QRs ==========

    @Test
    fun stalledPartialAnimatedScanResetsAfterTimeoutSoNewQrCompletes() {
        var now = 1_000L
        val timed = ScanSession(clockMs = { now }, stallTimeoutMs = 10_000L)
        val framesA = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10)
        val signedB64 = KatKit.case("kat-06").signedPsbt!!
        val framesB = UrEncoder.encode("crypto-psbt", Base64.getDecoder().decode(signedB64), 100, 10)
        assertTrue(framesB.size >= 3)

        // Start animated scan A
        assertTrue(timed.receive(framesA[0]) is Update.Progress)

        // Before timeout: stray plain QR and foreign animated UR are still ignored, and do not extend timeout
        now = 10_999L
        assertEquals(Update.Ignored, timed.receive("plain"))
        assertEquals(Update.Ignored, timed.receive(framesB[0]))

        // At timeout (elapsed >= 10_000 from last accepted part at 1_000): plain QR completes
        now = 11_000L
        val plainDone = timed.receive("plain") as Update.Complete
        assertEquals(notAPsbt, plainDone.payload)

        // Start A again, stall past timeout, then switch to animated scan B and verify exact completed PSBT
        assertTrue(timed.receive(framesA[0]) is Update.Progress)
        now = 21_000L
        var update: Update = Update.Ignored
        for (frame in framesB) {
            update = timed.receive(frame)
            if (update is Update.Complete) break
        }
        assertTrue("new animated scan B must complete after A stalled: $update", update is Update.Complete)
        assertEquals(ScannedPayload.Psbt(Base64.getDecoder().decode(signedB64)), (update as Update.Complete).payload)
    }

    @Test
    fun receivingProgressRefreshesStallTimeoutAndStillCompletesUnchanged() {
        var now = 0L
        val timed = ScanSession(clockMs = { now }, stallTimeoutMs = 10_000L)
        val frames = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10)
        assertTrue(frames.size >= 3)

        assertTrue(timed.receive(frames[0]) is Update.Progress)
        now = 6_000L
        assertTrue(timed.receive(frames[1]) is Update.Progress)
        // 9_999 ms after the second accepted part (15_999 ms after the first): still active
        now = 15_999L
        assertEquals(Update.Ignored, timed.receive("stray"))

        var update: Update = Update.Ignored
        for (i in 2 until frames.size) {
            // The first at once (the stray frame did not refresh the clock), the rest 5 s apart
            if (i > 2) now += 5_000L
            update = timed.receive(frames[i])
            if (update is Update.Complete) break
        }
        assertTrue("active animated scan with regular frames must complete", update is Update.Complete)
        val payload = (update as Update.Complete).payload as ScannedPayload.Invalid
        assertEquals(InvalidKind.PSBT, payload.kind)
    }

    // ========== One clock: expireIfStalled and the generation race ==========

    @Test
    fun expireIfStalledHasTheSameBoundaryAsReceive() {
        var now = 1_000L
        val timed = ScanSession(clockMs = { now }, stallTimeoutMs = 10_000L)
        assertEquals("nothing to expire", false, timed.expireIfStalled())
        val frames = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10)
        assertTrue(timed.receive(frames[0]) is Update.Progress)
        val gen = timed.currentGeneration()

        now = 10_999L
        assertEquals("one ms short", false, timed.expireIfStalled())
        assertTrue(timed.isCurrent(gen))
        now = 11_000L
        assertEquals("at the timeout", true, timed.expireIfStalled())
        assertEquals("expiring ends the generation", false, timed.isCurrent(gen))
        assertEquals("only once", false, timed.expireIfStalled())

        // The next scan, with the new generation, starts clean: a plain QR is refused, not ignored
        val fresh = timed.currentGeneration()
        assertEquals(notAPsbt, (timed.receive("plain", fresh) as Update.Complete).payload)
    }

    @Test
    fun aFrameOfAnExpiredGenerationIsIgnoredAndDoesNotRearmTheClock() {
        var now = 0L
        val timed = ScanSession(clockMs = { now }, stallTimeoutMs = 10_000L)
        val frames = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10)
        val gen = timed.currentGeneration()
        assertTrue(timed.receive(frames[0], gen) is Update.Progress)
        now = 10_000L
        assertTrue(timed.expireIfStalled())
        now = 10_500L
        assertEquals(Update.Ignored, timed.receive(frames[1], gen))
        now = 99_000L
        assertEquals("a stale frame left no partial scan to expire", false, timed.expireIfStalled())
    }

    @Test
    fun anUpdateDecodedWhileTheTimerExpiredTheScanIsIgnored() {
        var now = 0L
        lateinit var timed: ScanSession
        var expireDuringDecode = false
        timed = ScanSession(
            onDecode = { if (expireDuringDecode) { now += 10_000L; assertTrue(timed.expireIfStalled()) } },
            clockMs = { now },
            stallTimeoutMs = 10_000L,
        )
        val frames = UrEncoder.encode("crypto-psbt", psbtLikeBytes, 100, 10)
        val gen = timed.currentGeneration()
        assertTrue(timed.receive(frames[0], gen) is Update.Progress)
        expireDuringDecode = true
        // The decode of frame 1 would be Progress; the timer ended the scan meanwhile
        assertEquals(Update.Ignored, timed.receive(frames[1], gen))
        assertEquals(false, timed.isCurrent(gen))
        // and nothing of the abandoned scan is left to resume
        expireDuringDecode = false
        val next = timed.currentGeneration()
        assertEquals(notAPsbt, (timed.receive("plain", next) as Update.Complete).payload)
    }
}
