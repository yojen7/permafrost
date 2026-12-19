package io.github.yojen7.permafrost.core.qr

import io.github.yojen7.permafrost.core.qr.QRFrameAssembler.FrameResult
import io.github.yojen7.permafrost.core.qr.UrTestFrames.byteString
import io.github.yojen7.permafrost.core.qr.UrTestFrames.crc32
import io.github.yojen7.permafrost.core.qr.UrTestFrames.fragments
import io.github.yojen7.permafrost.core.qr.UrTestFrames.head
import io.github.yojen7.permafrost.core.qr.UrTestFrames.part
import io.github.yojen7.permafrost.core.qr.UrTestFrames.partCbor
import io.github.yojen7.permafrost.core.qr.UrTestFrames.single
import io.github.yojen7.permafrost.core.qr.UrTestFrames.uint
import io.github.yojen7.permafrost.core.qr.ur.FragmentChooser
import io.github.yojen7.permafrost.domain.service.scan.InvalidKind
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.Random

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
        assertEquals(ScannedPayload.Psbt(Base64.getDecoder().decode(psbtBase64)), scan(single("crypto-psbt", wellFormed)))
        assertEquals(ScannedPayload.Psbt(Base64.getDecoder().decode(psbtBase64)), scan(*twoParts(wellFormed).toTypedArray()))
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
        assertEquals(ScannedPayload.Psbt(Base64.getDecoder().decode(psbtBase64)), scan(honest1, honest2))
        val accepted = variants.mapNotNull { (label, cbor) ->
            QRFrameAssembler().receive(part("crypto-psbt", 1, 2, cbor)).takeIf { it != FrameResult.Ignored }?.let { "$label: $it" }
        }
        assertTrue("accepted: $accepted", accepted.isEmpty())
        for ((label, cbor) in variants) {
            // After one, the honest frames still join, from scratch
            assertEquals(label, ScannedPayload.Psbt(Base64.getDecoder().decode(psbtBase64)), scan(part("crypto-psbt", 1, 2, cbor), honest1, honest2))
        }
    }

    // ==================== U08-6 and U07-8: parts that disagree ====================

    /** A 30-byte message, a CBOR byte string of 28 bytes, as the three 10-byte fragments of a crypto-psbt. */
    private class Message(val payload: ByteArray) {
        val cbor = byteString(payload)
        val crc = crc32(cbor)
        val parts = fragments(cbor, 3)

        init {
            check(cbor.size == 30)
        }

        private val chooser = FragmentChooser(3)

        fun indexes(seqNum: Long) = chooser.choose(seqNum, crc).toList()

        fun seqNumFor(set: Set<Int>) = (4L..200_000L).first { indexes(it).toSet() == set }

        fun frame(seqNum: Long, data: ByteArray) = part("crypto-psbt", seqNum, 3, partCbor(seqNum, 3, 30, crc, data))

        /** The honest frame for [seqNum]: the XOR of its fragments. */
        fun frame(seqNum: Long) = frame(seqNum, indexes(seqNum).map { parts[it] }.reduce(UrTestFrames::xor))
    }

    private fun AssembledQR.bytes(): ByteArray = (this as AssembledQR.Ur).ur.bytes()!!

    /** What [frames] complete to, through the assembler: their bytes, "failed", or "incomplete". */
    private fun outcome(frames: List<String>): String {
        val assembler = QRFrameAssembler()
        for (frame in frames) {
            when (val result = assembler.receive(frame)) {
                is FrameResult.Complete -> return result.payload.bytes().joinToString("") { "%02x".format(it) }
                is FrameResult.Failed -> return "failed"
                else -> {}
            }
        }
        return "incomplete"
    }

    /**
     * Fragments 0 and 1 are known; then a part covering just those two carries other data. bcur-kotlin
     * kept the difference and XORed it into the next part, which covers fragment 2: the scan completed
     * with fragment 2 changed, bytes no frame said. With a difference that keeps the CRC-32, nothing
     * caught it. Now the contradicting part fails the scan.
     */
    @Test
    fun aPartThatContradictsTheOthersFailsTheScan() {
        val m = Message(ByteArray(28) { (0x70 + it).toByte() })
        val g = UrTestFrames.crcPreservingDelta(30, 20).copyOfRange(20, 30)
        val s01 = m.seqNumFor(setOf(0, 1))
        val s12 = m.seqNumFor(setOf(1, 2))
        val bad = m.frame(s01, UrTestFrames.xor(UrTestFrames.xor(m.parts[0], m.parts[1]), g))
        assertEquals("failed", outcome(listOf(m.frame(1), m.frame(2), bad, m.frame(s12))))
        // A pure part seen again with other data
        assertEquals("failed", outcome(listOf(m.frame(1), m.frame(1, ByteArray(10) { 0x55 }), m.frame(2), m.frame(3))))
        // The honest frames
        assertEquals(m.cbor.copyOfRange(2, 30).joinToString("") { "%02x".format(it) }, outcome(listOf(m.frame(1), m.frame(2), m.frame(s01), m.frame(s12))))
    }

    /**
     * Two animations with one header (type, part count, length and CRC-32: the second made so on
     * purpose) mixed in any order: the scan gives one of the two payloads, or fails. Never a mix of
     * them, and never bytes neither sent.
     */
    @Test
    fun twoAnimationsWithOneHeaderAreNeverJoinedIntoOtherBytes() {
        val a = Message(ByteArray(28) { (0x70 + it).toByte() })
        // b differs from a in bytes 16 to 23 of the CBOR, across fragments 1 and 2, with the same CRC-32
        val b = Message(UrTestFrames.xor(a.cbor, UrTestFrames.crcPreservingDelta(30, 16)).copyOfRange(2, 30))
        assertEquals(a.crc, b.crc)
        val mixed = listOf(a.seqNumFor(setOf(0, 1)), a.seqNumFor(setOf(1, 2)), a.seqNumFor(setOf(0, 2)), a.seqNumFor(setOf(0, 1, 2)))
        val framesA = (1L..3L).map { a.frame(it) } + mixed.map { a.frame(it) }
        val framesB = (1L..3L).map { b.frame(it) } + mixed.map { b.frame(it) }
        val hex = { m: Message -> m.cbor.copyOfRange(2, 30).joinToString("") { "%02x".format(it) } }
        val allowed = setOf(hex(a), hex(b), "failed", "incomplete")
        val random = Random(20261212L)
        val seen = mutableMapOf<String, Int>()
        repeat(500) {
            val order = (framesA + framesB).shuffled(random).take(4 + random.nextInt(11))
            val result = outcome(order)
            assertTrue("$result from $order", result in allowed)
            seen.merge(if (result == hex(a)) "a" else if (result == hex(b)) "b" else result, 1, Int::plus)
        }
        println("two animations, one header: $seen")
    }

    // ==================== U07-8 and U08-8: what a scan under way takes ====================

    /**
     * Mid-way through an animation, a single-part UR of the same type (another QR code in view)
     * isn't part of it. bcur-kotlin took it as the whole scan.
     */
    @Test
    fun aSinglePartUrIsNotTakenMidScan() {
        val animation = PSBTQREncoder.urFrames(psbt, QRDensity.LOW).map { it.lowercase() }
        val other = single("crypto-psbt", byteString(psbt.copyOf(40)))
        val assembler = QRFrameAssembler()
        assertTrue(assembler.receive(animation[0]) is FrameResult.Progress)
        assertEquals(FrameResult.Ignored, assembler.receive(other))
        var last: FrameResult = FrameResult.Ignored
        for (frame in animation.drop(1)) last = assembler.receive(frame)
        assertEquals(ScannedPayload.Psbt(Base64.getDecoder().decode(psbtBase64)), ScanPayloadClassifier.classify((last as FrameResult.Complete).payload))
        // Alone, it is a scan
        assertTrue(QRFrameAssembler().receive(other) is FrameResult.Complete)
    }
}
