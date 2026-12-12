// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/CborTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have.
// Trimmed with the code it tests: wrapInByteString, the same as encodeByteString, goes.

package com.gorunjinian.bcur

import com.gorunjinian.bcur.fountain.FountainEncoder
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class CborTest {
    @Test
    fun testCborPartRoundTrip() {
        val part = FountainEncoder.Part(12, 8, 100, 0x12345678, byteArrayOf(1, 5, 3, 3, 5))
        val cbor = part.toCborBytes()
        val part2 = FountainEncoder.Part.fromCborBytes(cbor)
        assertTrue(cbor.contentEquals(part2.toCborBytes()))
    }

    @Test
    fun testCborByteStringEncoding() {
        val data = TestUtils.hexToBytes("00112233445566778899aabbccddeeff")
        val cbor = Cbor.encodeByteString(data)
        assertEquals("5000112233445566778899aabbccddeeff", TestUtils.bytesToHex(cbor))
    }

    @Test
    fun testURWithCbor() {
        val data = TestUtils.hexToBytes("00112233445566778899aabbccddeeff")
        val cbor = Cbor.encodeByteString(data)
        val ur = UR("bytes", cbor)
        val encoded = UREncoder.encode(ur)
        assertEquals("ur:bytes/gdaebycpeofygoiyktlonlpkrksfutwyzmwmfyeozs", encoded)
    }
}
