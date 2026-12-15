// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/CborTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have. Trimmed and
// rewritten with the code it tests: FountainPart and Cbor.byteString in place of
// FountainEncoder.Part and Cbor.wrapInByteString, and the single-part UR from UrEncoder.

package io.github.yojen7.permafrost.core.qr.ur

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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

    // Permafrost's own: what the account export writes besides byte strings
    @Test
    fun theWrittenItemsAreTheShortestAndInOneOrder() {
        fun hex(cbor: ByteArray) = TestUtils.bytesToHex(cbor)
        assertEquals("f4f5", hex(Cbor.bool(false) + Cbor.bool(true)))
        assertEquals("17181818ff1901001a00010000", hex(Cbor.unsigned(23) + Cbor.unsigned(24) + Cbor.unsigned(255) + Cbor.unsigned(256) + Cbor.unsigned(65536)))
        assertEquals("6877706b6828403029", hex(Cbor.text("wpkh(@0)")))
        assertEquals("80", hex(Cbor.array()))
        assertEquals("820180", hex(Cbor.array(Cbor.unsigned(1), Cbor.array())))
        assertEquals("a201f40341ff", hex(Cbor.map(1L to Cbor.bool(false), 3L to Cbor.byteString(byteArrayOf(-1)))))
        assertEquals("d9019400", hex(Cbor.tagged(404, Cbor.unsigned(0))))
        assertEquals("d99d6f00", hex(Cbor.tagged(40303, Cbor.unsigned(0))))
        // One value, one encoding: a map's keys ascend, and none comes twice
        assertThrows(IllegalArgumentException::class.java) { Cbor.map(3L to Cbor.bool(true), 1L to Cbor.bool(true)) }
        assertThrows(IllegalArgumentException::class.java) { Cbor.map(1L to Cbor.bool(true), 1L to Cbor.bool(true)) }
        assertThrows(IllegalArgumentException::class.java) { Cbor.unsigned(-1) }
    }
}
