// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc.reference

import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.vendortest.json.boolean
import io.github.yojen7.permafrost.vendortest.json.jsonArray
import io.github.yojen7.permafrost.vendortest.json.jsonObject
import io.github.yojen7.permafrost.vendortest.json.jsonPrimitive
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertTrue

class KeyEncodingTestsCommon {
    @Test
    fun `valid keys`() {
        val tests = TestHelpers.readResourceAsJson("data/key_io_valid.json")
        val vectors = tests.jsonArray.filter { it.jsonArray.size == 3 }.map { it.jsonArray }
        assertEquals(70, vectors.size)
        vectors.forEach {
            var encoded: String = it[0].jsonPrimitive.content
            val hex: String = it[1].jsonPrimitive.content
            val isPrivkey = it[2].jsonObject["isPrivkey"]!!.jsonPrimitive.boolean
            val chain = it[2].jsonObject["chain"]!!.jsonPrimitive.content
            val tryCaseFlip = it[2].jsonObject["tryCaseFlip"]?.jsonPrimitive?.boolean ?: false
            if (isPrivkey) {
                val (version, data) = Base58Check.decode(encoded)
                assertTrue(version == Base58.Prefix.SecretKey || version == Base58.Prefix.SecretKeyTestnet)
                assertEquals(Hex.encode(data.take(32).toByteArray()), hex)
                val isCompressed = it[2].jsonObject["isCompressed"]?.jsonPrimitive?.boolean
                isCompressed?.let { flag ->
                    when (flag) {
                        false -> assertTrue(data.size == 32)
                        true -> assertTrue(data.size == 33 && data.last() == 1.toByte())
                    }
                }
            } else {
                when (encoded.first()) {
                    '1', 'm', 'n' -> {
                        val (version, data) = Base58Check.decode(encoded)
                        assertTrue(version == Base58.Prefix.PubkeyAddress || version == Base58.Prefix.PubkeyAddressTestnet)
                        assertEquals(
                            Script.parse(hex), listOf(
                                OP_DUP,
                                OP_HASH160,
                                OP_PUSHDATA(data),
                                OP_EQUALVERIFY,
                                OP_CHECKSIG
                            )
                        )
                    }
                    '2', '3' -> {
                        val (version, data) = Base58Check.decode(encoded)
                        assertTrue(version == Base58.Prefix.ScriptAddress || version == Base58.Prefix.ScriptAddressTestnet)
                        assertEquals(Script.parse(hex), listOf(OP_HASH160, OP_PUSHDATA(data), OP_EQUAL))
                    }
                    else -> {
                        if (tryCaseFlip) {
                            encoded = encoded.map { c ->
                                when (c) {
                                    in 'a'..'z' -> 'A' + (c - 'a')
                                    in 'A'..'Z' -> 'a' + (c - 'A')
                                    else -> c
                                }
                            }.joinToString("")
                        }
                        val prefix = when (chain) {
                            "main" -> "bc"
                            "test", "signet", "testnet4" -> "tb"
                            "regtest" -> "bcrt"
                            else -> throw IllegalArgumentException("invalid chain $chain")
                        }
                        require(encoded.startsWith(prefix, ignoreCase = true))
                        val (_, tag, program) = Bech32.decodeWitnessAddress(encoded)
                        assertEquals(Script.parse(hex), listOf(if (tag.toInt() == 0) OP_0 else ScriptEltMapping.code2elt.getValue(tag + 0x50), OP_PUSHDATA(program)))
                    }
                }
            }
        }
    }

    @Test
    fun `invalid keys`() {
        val tests = TestHelpers.readResourceAsJson("data/key_io_invalid.json")
        assertEquals(70, tests.jsonArray.size)
        tests.jsonArray.forEach {
            val value = it.jsonArray[0].jsonPrimitive.content
            assertTrue(!isValidBase58(value))
            assertTrue(!isValidBech32(value))
        }
    }

    private fun isValidBase58(value: String): Boolean {
        return try {
            val (prefix, bin) = Base58Check.decode(value)
            when (prefix) {
                Base58.Prefix.SecretKey, Base58.Prefix.SecretKeyTestnet -> {
                    PrivateKey(bin)
                    true
                }
                Base58.Prefix.PubkeyAddress, Base58.Prefix.PubkeyAddressTestnet -> bin.size == 20
                else -> false
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun isValidBech32(value: String): Boolean {
        return try {
            val (hrp, flag, bin) = Bech32.decodeWitnessAddress(value)
            when {
                flag == 0.toByte() && (hrp == "bc" || hrp == "tb" || hrp == "bcrt") && (bin.size == 20 || bin.size == 32) -> true
                else -> false
            }
        } catch (e: Exception) {
            false
        }
    }
}