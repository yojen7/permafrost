package com.gorunjinian.metrovault.core.qr

import com.gorunjinian.metrovault.core.qr.QRFrameAssembler.FrameResult
import com.gorunjinian.metrovault.core.qr.UrTestFrames.byteString
import com.gorunjinian.metrovault.core.qr.UrTestFrames.crc32
import com.gorunjinian.metrovault.core.qr.UrTestFrames.fragments
import com.gorunjinian.metrovault.core.qr.UrTestFrames.head
import com.gorunjinian.metrovault.core.qr.UrTestFrames.part
import com.gorunjinian.metrovault.core.qr.UrTestFrames.partCbor
import com.gorunjinian.metrovault.core.qr.UrTestFrames.single
import com.gorunjinian.metrovault.core.qr.UrTestFrames.uint
import com.gorunjinian.metrovault.domain.service.scan.InvalidKind
import com.gorunjinian.metrovault.domain.service.scan.ScanPayloadClassifier
import com.gorunjinian.metrovault.domain.service.scan.ScannedPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * A UR that is cut short, mixed or malformed is refused, and never read as other bytes. The cases
 * are the audit's (FINDINGS.md U08-4, U08-6, U08-8 and U07-8; U08BcurLibraryTest and
 * U07FrameMixingTest in the audit's test overlay), through the scanner's own path:
 * [QRFrameAssembler], then [ScanPayloadClassifier].
 */
class UrMalformedTest {

    /** A real PSBT: KAT kat-06's signed one, 499 bytes. */
    private val psbt = Base64.getDecoder().decode(QrEncoderIdentityTest.KAT06_SIGNED)
    private val psbtBase64 = Base64.getEncoder().encodeToString(psbt)

    /** Joins [frames] and classifies what they complete; null if they never complete. */
    private fun scan(vararg frames: String): ScannedPayload? {
        val assembler = QRFrameAssembler()
        for (frame in frames) {
            when (val result = assembler.receive(frame)) {
                is FrameResult.Complete -> return ScanPayloadClassifier.classify(result.payload)
                is FrameResult.Failed -> return ScannedPayload.Invalid(InvalidKind.UNREADABLE, result.reason)
                else -> {}
            }
        }
        return null
    }

    /** [message] as the two parts of a crypto-psbt UR, written by hand. */
    private fun twoParts(message: ByteArray): List<String> {
        val crc = crc32(message)
        return fragments(message, 2).mapIndexed { i, fragment ->
            part("crypto-psbt", i + 1L, 2, partCbor(i + 1L, 2, message.size.toLong(), crc, fragment))
        }
    }

    // ==================== U08-4: the UR's CBOR ====================

    /**
     * bcur-kotlin read the length of any head as a byte string's, and ignored what followed it: a
     * text string, an array, an integer or a tag in front of a PSBT's bytes was that PSBT.
     */
    @Test
    fun aPsbtUrWhoseCborIsNotExactlyOneByteStringIsRefused() {
        val n = psbt.size.toLong()
        val wellFormed = byteString(psbt)
        val malformed = mapOf(
            "a text string" to head(3, n) + psbt,
            "an array" to head(4, n) + psbt,
            "a map" to head(5, n) + psbt,
            "an unsigned integer" to head(0, n) + psbt,
            "a tag" to head(6, n) + psbt,
            "a tag on the byte string" to head(6, 24) + wellFormed,
            "a byte string and a byte more" to wellFormed + byteArrayOf(0),
            "a byte string and another" to wellFormed + byteString(byteArrayOf(1)),
            "a byte string cut short" to head(2, n + 1) + psbt,
            "an indefinite byte string" to byteArrayOf(0x5f) + wellFormed + byteArrayOf(0xff.toByte()),
            "a reserved length" to byteArrayOf(0x5c) + psbt,
            "a length of 2^32 + 499" to byteArrayOf(0x5b, 0, 0, 0, 1, 0, 0, (n shr 8).toByte(), n.toByte()) + psbt,
        )
        assertEquals(ScannedPayload.Psbt(psbtBase64), scan(single("crypto-psbt", wellFormed)))
        assertEquals(ScannedPayload.Psbt(psbtBase64), scan(*twoParts(wellFormed).toTypedArray()))
        val read = mutableListOf<String>()
        for ((label, cbor) in malformed) {
            for ((how, outcome) in listOf("single-part" to scan(single("crypto-psbt", cbor)), "in two parts" to scan(*twoParts(cbor).toTypedArray()))) {
                if (outcome !is ScannedPayload.Invalid) read += "$label, $how: $outcome"
            }
        }
        assertTrue("read as a PSBT: $read", read.isEmpty())
    }

    // ==================== U08-4: a fountain part's CBOR ====================

    /**
     * A part is `[seqNum, seqLen, messageLen, checksum, data]`, four unsigned 32-bit integers and a
     * byte string. bcur-kotlin cut 64-bit values to 32 bits (a seqLen of 2^32 + 2 was 2), read any
     * head as an integer's or an array's, and ignored what followed the part.
     */
    @Test
    fun aPartThatIsNotFiveFieldsOf32BitsIsIgnored() {
        val message = byteString(psbt)
        val crc = crc32(message)
        val (f0, f1) = fragments(message, 2)
        val len = message.size.toLong()
        val twoToThe32 = 1L shl 32
        val variants = mapOf(
            "seqLen 2^32 + 2" to partCbor(1, twoToThe32 + 2, len, crc, f0),
            "messageLen 2^32 + its length" to partCbor(1, 2, twoToThe32 + len, crc, f0),
            "checksum 2^32 + its CRC" to partCbor(1, 2, len, twoToThe32 + crc, f0),
            "seqNum 2^32 + 1" to partCbor(1 + twoToThe32, 2, len, crc, f0),
            "seqNum a negative integer" to head(4, 5) + head(1, 1) + uint(2) + uint(len) + uint(crc) + byteString(f0),
            "the fragment a text string" to head(4, 5) + uint(1) + uint(2) + uint(len) + uint(crc) + head(3, f0.size.toLong()) + f0,
            "a map, not an array" to head(5, 5) + uint(1) + uint(2) + uint(len) + uint(crc) + byteString(f0),
            "a byte after the part" to partCbor(1, 2, len, crc, f0) + byteArrayOf(0),
            "six items" to head(4, 6) + uint(1) + uint(2) + uint(len) + uint(crc) + byteString(f0) + uint(0),
            "cut short" to partCbor(1, 2, len, crc, f0).let { it.copyOfRange(0, it.size - 1) },
        )
        val honest1 = part("crypto-psbt", 1, 2, partCbor(1, 2, len, crc, f0))
        val honest2 = part("crypto-psbt", 2, 2, partCbor(2, 2, len, crc, f1))
        assertEquals(ScannedPayload.Psbt(psbtBase64), scan(honest1, honest2))
        val accepted = variants.mapNotNull { (label, cbor) ->
            QRFrameAssembler().receive(part("crypto-psbt", 1, 2, cbor)).takeIf { it != FrameResult.Ignored }?.let { "$label: $it" }
        }
        assertTrue("accepted: $accepted", accepted.isEmpty())
        for ((label, cbor) in variants) {
            // After one, the honest frames still join, from scratch
            assertEquals(label, ScannedPayload.Psbt(psbtBase64), scan(part("crypto-psbt", 1, 2, cbor), honest1, honest2))
        }
    }
}
