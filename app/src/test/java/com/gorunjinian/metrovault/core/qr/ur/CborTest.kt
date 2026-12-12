// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/CborTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have. Trimmed and
// rewritten with the code it tests: FountainPart and Cbor.byteString in place of
// FountainEncoder.Part and Cbor.wrapInByteString, and the single-part UR from UrEncoder.

package com.gorunjinian.metrovault.core.qr.ur

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CborTest {
    @Test
    fun testCborPartRoundTrip() {
        val part = FountainPart(12, 8, 100, 0x12345678, byteArrayOf(1, 5, 3, 3, 5))
        val cbor = part.toCbor()
        val part2 = FountainPart.fromCbor(cbor)
        assertTrue(cbor.contentEquals(part2.toCbor()))
    }

    @Test
    fun testCborByteStringEncoding() {
        val data = TestUtils.hexToBytes("00112233445566778899aabbccddeeff")
        val cbor = Cbor.byteString(data)
        assertEquals("5000112233445566778899aabbccddeeff", TestUtils.bytesToHex(cbor))
    }

    @Test
    fun testURWithCbor() {
        val data = TestUtils.hexToBytes("00112233445566778899aabbccddeeff")
        val encoded = UrEncoder.encode("bytes", data, 1000, 10).single()
        assertEquals("ur:bytes/gdaebycpeofygoiyktlonlpkrksfutwyzmwmfyeozs", encoded)
    }
}
