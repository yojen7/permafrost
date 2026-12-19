// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/DecoderLimitsTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have. The two CBOR nesting cases
// go with CborItem, the general CBOR codec, which Permafrost does not import.
// Trimmed with the code it tests: the decoder's limit is the fixed one, so the two cases of a
// caller's limit go. Moved into core/qr/ur and rewritten with the code: UrDecoder in place of
// URDecoder, and a part count past the limit fails the scan rather than being ignored.

package io.github.yojen7.permafrost.core.qr.ur

import org.junit.Test
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * A UR comes from whoever shows the QR code, so what it declares must not decide how much memory
 * or stack decoding it takes.
 */
class DecoderLimitsTest {

    /** A multi-part UR part whose CBOR agrees with its `seqNum-seqLen` text, as the decoder requires. */
    private fun urPart(seqLen: Int, messageLen: Int, data: ByteArray = ByteArray(10) { 1 }, seqNum: Long = 1): String {
        val part = FountainPart(seqNum, seqLen, messageLen, 0L, data)
        return "ur:bytes/$seqNum-$seqLen/" + Bytewords.encode(part.toCbor())
    }

    private val taken = UrDecoder.Result.Taken
    private val ignored = UrDecoder.Result.Ignored
    private val tooMany = UrDecoder.Result.Failed(UrDecoder.Failure.TOO_MANY_PARTS)
    private val tooLarge = UrDecoder.Result.Failed(UrDecoder.Failure.TOO_LARGE)

    // ========== Fragment counts ==========

    /** One frame used to make the decoder build a set of two billion indexes. */
    @Test
    fun aPartDeclaringTwoBillionFragmentsIsRefusedBeforeAnythingIsAllocated() {
        val decoder = UrDecoder()
        assertEquals(tooMany, decoder.receive(urPart(seqLen = 2_000_000_000, messageLen = 10)))
        assertEquals(0, decoder.partCount)
    }

    @Test
    fun theDefaultLimitAcceptsTenThousandFragmentsAndNoMore() {
        assertEquals(10_000, UrDecoder.MAX_PART_COUNT)
        assertEquals(taken, UrDecoder().receive(urPart(seqLen = 10_000, messageLen = 99_995)))
        assertEquals(tooMany, UrDecoder().receive(urPart(seqLen = 10_001, messageLen = 99_995)))
    }

    // ========== Parts that contradict themselves ==========

    /**
     * One 10-byte fragment can't hold an 11-byte message. The part was accepted, and joining the
     * fragments then threw IndexOutOfBoundsException out of receivePart.
     */
    @Test
    fun aMessageLongerThanItsFragmentsCanHoldIsRefused() {
        assertEquals(ignored, UrDecoder().receive(urPart(seqLen = 1, messageLen = 11)))
        assertEquals(ignored, UrDecoder().receive(urPart(seqLen = 3, messageLen = 31)))
        // A message that fills its fragments exactly is fine
        assertEquals(taken, UrDecoder().receive(urPart(seqLen = 3, messageLen = 30)))
    }

    @Test
    fun anEmptyFragmentOrMessageIsRefused() {
        assertEquals(ignored, UrDecoder().receive(urPart(seqLen = 2, messageLen = 0)))
        assertEquals(ignored, UrDecoder().receive(urPart(seqLen = 2, messageLen = 1, data = ByteArray(0))))
    }

    @Test
    fun sequenceNumberZeroIsRefused() {
        // Sequence numbers start at 1; 0 named fragment -1
        assertEquals(ignored, UrDecoder().receive(urPart(seqLen = 3, messageLen = 30, seqNum = 0)))
    }

    // ========== Fragment length and total message size caps ==========

    @Test
    fun fragmentLengthAboveCapIsRefusedBeforeAllocation() {
        val atCap = ByteArray(UrDecoder.MAX_FRAGMENT_LEN) { 1 }
        val aboveCap = ByteArray(UrDecoder.MAX_FRAGMENT_LEN + 1) { 1 }

        assertEquals(taken, UrDecoder().receive(urPart(seqLen = 2, messageLen = atCap.size + 1, data = atCap)))

        val decoder = UrDecoder()
        assertEquals(tooLarge, decoder.receive(urPart(seqLen = 2, messageLen = aboveCap.size + 1, data = aboveCap)))
        assertEquals(0, decoder.partCount)
    }

    @Test
    fun totalMessageSizeAboveCapIsRefusedBeforeAllocation() {
        val frag = ByteArray(2_048) { 1 }
        val maxParts = UrDecoder.MAX_MESSAGE_LEN / frag.size
        assertEquals(taken, UrDecoder().receive(urPart(seqLen = maxParts, messageLen = UrDecoder.MAX_MESSAGE_LEN, data = frag)))

        val overCap = UrDecoder()
        assertEquals(
            tooLarge,
            overCap.receive(urPart(seqLen = maxParts + 1, messageLen = UrDecoder.MAX_MESSAGE_LEN + 1, data = frag)),
        )
        assertEquals(0, overCap.partCount)

        // QR v40 hostile sequence: 10,000 parts x 2,100 bytes (~21 MB) is refused before allocation
        val qrV40Hostile = UrDecoder()
        assertEquals(
            tooLarge,
            qrV40Hostile.receive(urPart(seqLen = 10_000, messageLen = 21_000_000, data = ByteArray(2_100) { 1 })),
        )
        assertEquals(0, qrV40Hostile.partCount)
    }

    @Test
    fun intOverflowProductInJoinIsRefusedByStart() {
        // seqLen * fragmentLen = 10_000 * 214_749 = 2_147_490_000 > Int.MAX_VALUE (wraps negative in 32-bit Int)
        val decoder = FountainDecoder()
        val overflowPart = FountainPart(
            seqNum = 1,
            seqLen = 10_000,
            messageLen = Int.MAX_VALUE,
            checksum = 0L,
            data = ByteArray(214_749),
        )
        assertFalse(decoder.receive(overflowPart))
        assertEquals(0, decoder.partCount)
    }

    // ========== Foreign over-long frame mid-scan ==========

    @Test
    fun foreignFrameWithTooManyPartsIsIgnoredWithoutAbortingActiveScan() {
        val payload = ByteArray(120) { (it * 7).toByte() }
        val frames = UrEncoder.encode("crypto-psbt", payload, maxFragmentLen = 50, minFragmentLen = 10)
        assertTrue(frames.size >= 3)

        val decoder = UrDecoder()
        assertEquals(taken, decoder.receive(frames[0]))

        // Foreign type with an over-long part count (even malformed body) must be ignored
        assertEquals(ignored, decoder.receive(urPart(seqLen = 2_000_000_000, messageLen = 10)))
        assertEquals(ignored, decoder.receive("ur:other/1-999999999999999999999/notbytewords"))

        // Same type but mismatched over-long part count must also be ignored
        val sameTypeOverLong = "ur:crypto-psbt/1-2000000000/" +
            Bytewords.encode(FountainPart(1L, 2_000_000_000, 10, 0L, ByteArray(10) { 1 }).toCbor())
        assertEquals(ignored, decoder.receive(sameTypeOverLong))
        assertEquals(ignored, decoder.receive("ur:crypto-psbt/1-999999999999999999999/notbytewords"))

        // Active scan still finishes cleanly
        var complete: UrDecoder.Result.Complete? = null
        for (i in 1 until frames.size) {
            val res = decoder.receive(frames[i])
            if (res is UrDecoder.Result.Complete) complete = res
        }
        assertTrue("active scan must still complete after foreign over-long frames", complete != null)
        assertEquals("crypto-psbt", complete!!.ur.type)
        assertArrayEquals(payload, complete.ur.bytes())
    }

    // ========== An over-size first part fails visibly; mid-scan it is ignored ==========

    @Test
    fun anOverSizeFirstPartFailsTheScanOnlyWhenNoScanIsActive() {
        val payload = ByteArray(120) { (it * 7).toByte() }
        val frames = UrEncoder.encode("crypto-psbt", payload, maxFragmentLen = 50, minFragmentLen = 10)
        val big = urPart(seqLen = 2, messageLen = UrDecoder.MAX_FRAGMENT_LEN + 2, data = ByteArray(UrDecoder.MAX_FRAGMENT_LEN + 1) { 1 })

        assertEquals(tooLarge, UrDecoder().receive(big))

        val active = UrDecoder()
        assertEquals(taken, active.receive(frames[0]))
        assertEquals(ignored, active.receive(big))
        // Of the same type and part count, so only the size caps decide: still ignored
        val sameScan = urPart(seqLen = active.partCount, messageLen = UrDecoder.MAX_MESSAGE_LEN + 1, data = ByteArray(2_048) { 1 })
            .replace("ur:bytes/", "ur:crypto-psbt/")
        assertEquals(ignored, active.receive(sameScan))
    }

    @Test
    fun theAssemblerSaysWhyAnOverSizeFirstPartFailed() {
        val big = urPart(seqLen = 2, messageLen = UrDecoder.MAX_MESSAGE_LEN + 1, data = ByteArray(2_048) { 1 })
        val result = io.github.yojen7.permafrost.core.qr.QRFrameAssembler().receive(big)
        assertEquals(io.github.yojen7.permafrost.core.qr.QRFrameAssembler.FrameResult.Failed("This animated QR code is larger than any transaction Permafrost signs, so it stopped reading it."), result)
    }
}
