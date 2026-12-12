package com.gorunjinian.metrovault.scan

import com.gorunjinian.metrovault.core.qr.UrTestFrames
import com.gorunjinian.metrovault.core.qr.ur.UrEncoder
import com.gorunjinian.metrovault.domain.service.scan.InvalidKind
import com.gorunjinian.metrovault.domain.service.scan.ScanSession
import com.gorunjinian.metrovault.domain.service.scan.ScanSession.Update
import com.gorunjinian.metrovault.domain.service.scan.ScannedPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.Random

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
}
