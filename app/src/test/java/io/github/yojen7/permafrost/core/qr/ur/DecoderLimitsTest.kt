// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/DecoderLimitsTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have. The two CBOR nesting cases
// go with CborItem, the general CBOR codec, which Permafrost does not import.
// Trimmed with the code it tests: the decoder's limit is the fixed one, so the two cases of a
// caller's limit go. Moved into core/qr/ur and rewritten with the code: UrDecoder in place of
// URDecoder, and a part count past the limit fails the scan rather than being ignored.

package io.github.yojen7.permafrost.core.qr.ur

import org.junit.Test
import org.junit.Assert.assertEquals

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
}
