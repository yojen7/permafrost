package com.gorunjinian.metrovault.scan

import com.gorunjinian.bcur.UR
import com.gorunjinian.bcur.UREncoder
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
        val encoder = UREncoder(UR.fromBytes(psbtLikeBytes, "crypto-psbt"), 100, 10, 0)
        val first = receive(encoder.nextPart())
        assertTrue("$first", first is Update.Progress)
        assertTrue((first as Update.Progress).label.endsWith("% BC-UR"))

        var update: Update = first
        var frames = 1
        while (update !is Update.Complete && frames < 2_000) {
            update = receive(encoder.nextPart())
            frames++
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
        val encoder = UREncoder(UR.fromBytes(psbtLikeBytes, "crypto-psbt"), 100, 10, 0)
        assertTrue(receive(encoder.nextPart()) is Update.Progress)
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
     * bcur's CBOR parser recurses once per nesting level, with no limit, so deeply nested CBOR
     * overflowed the stack. The StackOverflowError escaped every `catch (Exception)` on the way and
     * ended the camera's frame loop, crashing the app. Only PSBT UR types are decoded now, and a
     * PSBT's bytes are read without CBOR nesting, but the session still turns such an error into
     * an unreadable scan, and the scanner keeps working.
     */
    @Test
    fun aUrThatCantBeDecodedIsAnUnreadableScanNotACrash() {
        val nested = ByteArray(200_000) { 0x81.toByte() } + byteArrayOf(0x00)  // [[[ … [0] … ]]]

        val payload = complete(UREncoder.encode(UR("crypto-psbt", nested)))

        assertTrue("$payload", payload is ScannedPayload.Invalid)
        assertEquals(notAPsbt, complete("plain"))
    }
}
