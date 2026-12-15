// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/fountain/FountainDecoderTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have.
// Trimmed with the code it tests: the parts from 101 on come from TestUtils' mixing encoder.
// Moved into core/qr/ur and rewritten with the code: FountainDecoder.receive and its Result, and
// the parts from TestUtils.MixingEncoder, whose parts 1 to seqLen are the pure fragments.

package io.github.yojen7.permafrost.core.qr.ur

import org.junit.Test
import org.junit.Assert.assertArrayEquals

class FountainDecoderTest {
    @Test
    fun testDecoder() {
        val message = TestUtils.makeMessage(32767, "Wolf")
        val encoder = TestUtils.MixingEncoder(message, 1000, 10)
        val decoder = FountainDecoder()

        var seqNum = 0L
        do {
            val part = encoder.part(++seqNum)
            decoder.receive(part)
        } while (decoder.result == null)

        assertArrayEquals(message, (decoder.result as FountainDecoder.Result.Complete).message)
    }

    @Test
    fun testDecoderHighFirstSeq() {
        val message = TestUtils.makeMessage(32767, "Wolf")
        val encoder = TestUtils.MixingEncoder(message, 1000, 10)
        val decoder = FountainDecoder()

        var seqNum = 100L
        do {
            val part = encoder.part(++seqNum)
            decoder.receive(part)
        } while (decoder.result == null)

        assertArrayEquals(message, (decoder.result as FountainDecoder.Result.Complete).message)
    }
}
