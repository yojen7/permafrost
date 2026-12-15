// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/SHA256Test.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have. With the code
// it tests: bcur-kotlin's SHA256 gives way to the platform's (MessageDigest SHA-256, which seeds
// Xoshiro256StarStar), and the answers are checked against that.

package io.github.yojen7.permafrost.core.qr.ur

import org.junit.Test
import org.junit.Assert.assertEquals

class SHA256Test {
    @Test
    fun testEmptyInput() {
        // SHA-256("") = e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
        val hash = sha256(ByteArray(0))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", TestUtils.bytesToHex(hash))
    }

    @Test
    fun testShortInput() {
        // SHA-256("abc") = ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad
        val hash = sha256("abc".encodeToByteArray())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", TestUtils.bytesToHex(hash))
    }

    @Test
    fun test55ByteInput() {
        // Edge case: 55 bytes + 9 padding bytes = 64 (exact block boundary)
        // SHA-256 of 55 zero bytes
        val hash = sha256(ByteArray(55))
        assertEquals("02779466cdec163811d078815c633f21901413081449002f24aa3e80f0b88ef7", TestUtils.bytesToHex(hash))
    }

    @Test
    fun test56ByteInput() {
        // 56 bytes requires two blocks (56 + 1 + 8 = 65 > 64)
        val hash = sha256(ByteArray(56))
        assertEquals("d4817aa5497628e7c77e6b606107042bbba3130888c5f47a375e6179be789fbb", TestUtils.bytesToHex(hash))
    }

    @Test
    fun test119ByteInput() {
        // Another edge case: 119 + 9 = 128 (exact two-block boundary)
        val hash = sha256(ByteArray(119))
        assertEquals("f616b0d54e78571a9611f343c9f8e022e859e920381ab0e4d3da01e193a7bd7e", TestUtils.bytesToHex(hash))
    }

    private fun sha256(data: ByteArray): ByteArray = java.security.MessageDigest.getInstance("SHA-256").digest(data)
}
