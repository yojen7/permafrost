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

import io.github.yojen7.permafrost.btc.TestHelpers
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.hashForSigning
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.vendortest.json.int
import io.github.yojen7.permafrost.vendortest.json.jsonArray
import io.github.yojen7.permafrost.vendortest.json.jsonPrimitive
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals

class SigHashTestsCommon {

    @Test
    fun `reference client sighash test`() {
        val json = TestHelpers.readResourceAsJson("data/sighash.json")
        // 	["raw_transaction, script, input_index, hashType, signature_hash (result)"],
        var count = 0
        json.jsonArray.filter { it.jsonArray.size == 5 }.map { it.jsonArray }.forEach {
            val rawTx = it[0].jsonPrimitive.content
            val script = it[1].jsonPrimitive.content
            val inputIndex = it[2].jsonPrimitive.int
            val hashType = it[3].jsonPrimitive.int
            val signatureHash = it[4].jsonPrimitive.content
            val tx = Transaction.read(rawTx)
            val hash = tx.hashForSigning(inputIndex, Hex.decode(script), hashType)
            assertEquals(signatureHash, Hex.encode(hash.reversed().toByteArray()))
            count += 1
        }
        assertEquals(500, count)
    }

}
