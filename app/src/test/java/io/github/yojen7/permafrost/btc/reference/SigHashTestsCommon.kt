// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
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
