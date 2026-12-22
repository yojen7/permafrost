// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md
package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFailsWith

class ByteVectorTestsCommon {

    @Test
    fun `equality between different byte vectors`() {
        assertEquals(
            ByteVector32("0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"),
            ByteVector(Hex.decode("FFFF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0000"), 2, 32)
        )
        assertEquals(
            ByteVector("0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"),
            ByteVector32(Hex.decode("FFFF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0000"), 2)
        )
        assertEquals(
            ByteVector64("FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210"),
            ByteVector(Hex.decode("0000FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FFFF"), 2, 64)
        )
        assertEquals(
            ByteVector("FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210"),
            ByteVector64(Hex.decode("0000FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FFFF"), 2)
        )
    }

    @Test
    fun `bad sized vectors`() {
        assertEquals("offset (0) + size (32) must be <= buffer size (8)", assertFailsWith<IllegalArgumentException> { ByteVector32("0123456789ABCDEF") }.message)
        assertEquals("offset (8) + size (32) must be <= buffer size (32)", assertFailsWith<IllegalArgumentException> { ByteVector32(Hex.decode("0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"), 8) }.message)
        assertEquals("offset (0) + size (64) must be <= buffer size (16)", assertFailsWith<IllegalArgumentException> { ByteVector64("0123456789ABCDEF0123456789ABCDEF") }.message)
        assertEquals(
            "offset (16) + size (64) must be <= buffer size (64)",
            assertFailsWith<IllegalArgumentException> { ByteVector64(Hex.decode("FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210"), 16) }.message
        )
    }

    @Test
    fun `concat byte vectors`() {
        assertEquals(ByteVector("010203").concat(ByteVector("0405")), ByteVector("0102030405"))
        assertEquals(ByteVector("010203").concat(ByteVector("0405")).concat(ByteVector("0607")), ByteVector("01020304050607"))
        assertEquals(ByteVector("010203").concat(listOf()), ByteVector("010203"))
        assertEquals(ByteVector("010203").concat(listOf(ByteVector("0405"))), ByteVector("0102030405"))
        assertEquals(ByteVector("010203").concat(listOf(ByteVector("0405"), ByteVector("06"), ByteVector("0708"))), ByteVector("0102030405060708"))
    }

    @Test
    fun `slice byte vectors`() {
        val v = ByteVector("0102030405060708090a0b0c0d0e0f")
        val v1 = v.slice(3, 11)
        assertEquals(v1.toHex(), "0405060708090a0b")
        val v2 = v1.slice(1, 5)
        assertEquals(v2.toHex(), "05060708")
        val v3 = v.slice(4, 8)
        assertEquals(v2, v3)
        val v4 = v1.concat(v2)
        assertEquals(v4.toHex(), "0405060708090a0b05060708")
        val v5 = v4.slice(5, 10)
        assertEquals(v5.toHex(), "090a0b0506")
    }

    @Test
    fun `take and drop`() {
        val v = ByteVector("0102030405060708090a0b0c0d0e0f")
        assertEquals(v.take(0), ByteVector.empty)
        assertEquals(v, v.drop(0))
        assertEquals(v.drop(2).drop(3).toHex(), "060708090a0b0c0d0e0f")
        assertEquals(v.drop(2).take(3).toHex(), "030405")
    }

    @Test
    fun `reverse a byteVector32`() {
        assertEquals(
            ByteVector32("0f0e0d0c0b0a090807060504030201000f0e0d0c0b0a09080706050403020100"),
            ByteVector32("000102030405060708090a0b0c0d0e0f000102030405060708090a0b0c0d0e0f").reversed()
        )
    }
}
