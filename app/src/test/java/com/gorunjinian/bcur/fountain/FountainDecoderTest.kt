// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/fountain/FountainDecoderTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have.
// Trimmed with the code it tests: the parts from 101 on come from TestUtils.fountainPart.

package com.gorunjinian.bcur.fountain

import com.gorunjinian.bcur.ResultType
import com.gorunjinian.bcur.TestUtils
import org.junit.Test
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals

class FountainDecoderTest {
    @Test
    fun testDecoder() {
        val message = TestUtils.makeMessage(32767, "Wolf")
        val encoder = FountainEncoder(message, 1000, 10)
        val decoder = FountainDecoder()

        do {
            val part = encoder.nextPart()
            decoder.receivePart(part)
        } while (decoder.result == null)

        assertEquals(ResultType.SUCCESS, decoder.result!!.type)
        assertArrayEquals(message, decoder.result!!.data)
    }

    @Test
    fun testDecoderHighFirstSeq() {
        val message = TestUtils.makeMessage(32767, "Wolf")
        val encoder = FountainEncoder(message, 1000, 10)
        val decoder = FountainDecoder()

        var seqNum = 100L
        do {
            val part = TestUtils.fountainPart(encoder, ++seqNum)
            decoder.receivePart(part)
        } while (decoder.result == null)

        assertEquals(ResultType.SUCCESS, decoder.result!!.type)
        assertArrayEquals(message, decoder.result!!.data)
    }
}
