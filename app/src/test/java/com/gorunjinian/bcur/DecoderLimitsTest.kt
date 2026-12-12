// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/DecoderLimitsTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have. The two CBOR nesting cases
// go with CborItem, the general CBOR codec, which Permafrost does not import.
// Trimmed with the code it tests: the decoder's limit is the fixed one, so the two cases of a
// caller's limit go.

package com.gorunjinian.bcur

import com.gorunjinian.bcur.fountain.FountainDecoder
import com.gorunjinian.bcur.fountain.FountainEncoder
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * A UR comes from whoever shows the QR code, so what it declares must not decide how much memory
 * or stack decoding it takes.
 */
class DecoderLimitsTest {

    /** A multi-part UR part whose CBOR agrees with its `seqNum-seqLen` text, as bcur requires. */
    private fun urPart(seqLen: Int, messageLen: Int, data: ByteArray = ByteArray(10) { 1 }, seqNum: Long = 1): String {
        val part = FountainEncoder.Part(seqNum, seqLen, messageLen, 0L, data)
        return "ur:bytes/$seqNum-$seqLen/" + Bytewords.encode(part.toCborBytes())
    }

    // ========== Fragment counts ==========

    /** One frame used to make the decoder build a set of two billion indexes. */
    @Test
    fun aPartDeclaringTwoBillionFragmentsIsRefusedBeforeAnythingIsAllocated() {
        val decoder = URDecoder()
        assertFalse(decoder.receivePart(urPart(seqLen = 2_000_000_000, messageLen = 10)))
        assertEquals(0, decoder.expectedPartCount)
    }

    @Test
    fun theDefaultLimitAcceptsTenThousandFragmentsAndNoMore() {
        assertEquals(10_000, FountainDecoder.MAX_PART_COUNT)
        assertTrue(URDecoder().receivePart(urPart(seqLen = 10_000, messageLen = 99_995)))
        assertFalse(URDecoder().receivePart(urPart(seqLen = 10_001, messageLen = 99_995)))
    }

    // ========== Parts that contradict themselves ==========

    /**
     * One 10-byte fragment can't hold an 11-byte message. The part was accepted, and joining the
     * fragments then threw IndexOutOfBoundsException out of receivePart.
     */
    @Test
    fun aMessageLongerThanItsFragmentsCanHoldIsRefused() {
        assertFalse(URDecoder().receivePart(urPart(seqLen = 1, messageLen = 11)))
        assertFalse(URDecoder().receivePart(urPart(seqLen = 3, messageLen = 31)))
        // A message that fills its fragments exactly is fine
        assertTrue(URDecoder().receivePart(urPart(seqLen = 3, messageLen = 30)))
    }

    @Test
    fun anEmptyFragmentOrMessageIsRefused() {
        assertFalse(URDecoder().receivePart(urPart(seqLen = 2, messageLen = 0)))
        assertFalse(URDecoder().receivePart(urPart(seqLen = 2, messageLen = 1, data = ByteArray(0))))
    }

    @Test
    fun sequenceNumberZeroIsRefused() {
        // Sequence numbers start at 1; 0 named fragment -1
        assertFalse(URDecoder().receivePart(urPart(seqLen = 3, messageLen = 30, seqNum = 0)))
    }
}
