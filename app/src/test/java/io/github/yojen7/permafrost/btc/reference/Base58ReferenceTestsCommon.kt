/*
 * Copyright 2020 ACINQ SAS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc.reference

import io.github.yojen7.permafrost.btc.Base58
import io.github.yojen7.permafrost.btc.Base58Check
import io.github.yojen7.permafrost.btc.TestHelpers
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.vendortest.json.boolean
import io.github.yojen7.permafrost.vendortest.json.jsonArray
import io.github.yojen7.permafrost.vendortest.json.jsonObject
import io.github.yojen7.permafrost.vendortest.json.jsonPrimitive
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals

class Base58ReferenceTestsCommon {
    @Test
    fun `reference encode-decode test`() {
        val tests = TestHelpers.readResourceAsJson("data/base58_encode_decode.json")
        val vectors = tests.jsonArray.filter { it.jsonArray.size == 2 }.map { it.jsonArray }
        assertEquals(21, vectors.size)
        vectors.forEach {
            val hex = it[0].jsonPrimitive.content
            val expected = it[1].jsonPrimitive.content
            assertEquals(Base58.encode(Hex.decode(hex)), expected)
            val decoded = Base58.decode(expected)
            assertEquals(Hex.encode(decoded).lowercase(), hex.lowercase())
        }
    }

    @Test
    fun `reference valid keys test`() {
        val tests = TestHelpers.readResourceAsJson("data/base58_keys_valid.json")
        assertEquals(50, tests.jsonArray.size)
        tests.jsonArray.forEach {
            val base58: String = it.jsonArray[0].jsonPrimitive.content
            val (version, data) = Base58Check.decode(base58)
            val hex: String = it.jsonArray[1].jsonPrimitive.content
            val isPrivkey = it.jsonArray[2].jsonObject["isPrivkey"]!!.jsonPrimitive.boolean
            val isTestnet = it.jsonArray[2].jsonObject["isTestnet"]!!.jsonPrimitive.boolean
            if (isPrivkey) {
                val compressed = it.jsonArray[2].jsonObject["isCompressed"]!!.jsonPrimitive.boolean
                when (compressed) {
                    true -> {
                        assertEquals(data.size, 33)
                        assertEquals(data.last(), 1.toByte())
                        assertEquals(Hex.encode(data.take(32).toByteArray()), hex)
                    }
                    false -> {
                        assertEquals(data.size, 32)
                        assertEquals(Hex.encode(data), hex)
                    }
                }
            } else {
                val addrType = it.jsonArray[2].jsonObject["addrType"]!!.jsonPrimitive.content
                when (Pair(addrType, isTestnet)) {
                    "pubkey" to true -> assertEquals(version, Base58.Prefix.PubkeyAddressTestnet)
                    "pubkey" to false -> assertEquals(version, Base58.Prefix.PubkeyAddress)
                    "script" to true -> assertEquals(version, Base58.Prefix.ScriptAddressTestnet)
                    "script" to false -> assertEquals(version, Base58.Prefix.ScriptAddress)
                }
                assertEquals(Base58Check.encode(version, data), base58)
            }
        }
    }
}