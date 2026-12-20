// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFailsWith
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFalse

class Base58TestsCommon {
    @Test
    fun `basic encode-decode tests`() {
        assertEquals("JxF12TrwUP45BMd", Base58.encode("Hello World".encodeToByteArray()))
        assertEquals("1", Base58.encode(ByteArray(1)))
        assertEquals("1111111", Base58.encode(ByteArray(7)))
        assertEquals("", Base58.encode(ByteArray(0)))
    }

    @Test
    fun `checksum errors do not repeat the encoded input`() {
        val encoded = Base58Check.encode(Base58.Prefix.PubkeyAddress, ByteArray(20) { 7 })
        val corrupted = encoded.dropLast(1) + if (encoded.last() == '1') '2' else '1'
        val error = assertFailsWith<IllegalArgumentException> { Base58Check.decode(corrupted) }
        assertEquals("invalid Base58Check checksum", error.message)
        assertFalse(error.message!!.contains(corrupted))
    }

    @Test
    fun `invalid characters have one error type`() {
        assertFailsWith<IllegalArgumentException> { Base58.decode("0") }
        assertFailsWith<IllegalArgumentException> { Base58.decode("\u0100") }
    }
}