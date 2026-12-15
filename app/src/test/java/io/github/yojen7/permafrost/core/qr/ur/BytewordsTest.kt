// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/BytewordsTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have.
// Trimmed with the code it tests: the standard and URI styles, which UR doesn't use, go. Moved
// into core/qr/ur with the code.

package io.github.yojen7.permafrost.core.qr.ur

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class BytewordsTest {
    @Test
    fun testBytewordsMinimal() {
        val input = TestUtils.hexToBytes("d9012ca20150c7098580125e2ab0981253468b2dbc5202d8641947da")
        val encoded = Bytewords.encode(input)
        assertEquals("taaddwoeadgdstaslplabghydrpfmkbggufgludprfgmaotpiecffltntddwgmrp", encoded)
        val decoded = Bytewords.decode(encoded)
        assertTrue(input.contentEquals(decoded))
    }

    @Test
    fun testBytewordsRoundTrip() {
        val input = "Hello, world!".encodeToByteArray()
        val encoded = Bytewords.encode(input)
        val decoded = Bytewords.decode(encoded)
        assertTrue(input.contentEquals(decoded))
        assertEquals((input.size + 4) * 2, encoded.length)
    }
}
