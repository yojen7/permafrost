// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc.reference

import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.vendortest.json.*
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals

class TransactionTestsCommon {

    @Test
    fun `reference transactions read and write back unchanged`() {
        for ((file, count) in listOf("data/tx_valid.json" to 122, "data/tx_invalid.json" to 97)) {
            val txs = TestHelpers.readResourceAsJson(file).jsonArray.filter { it.jsonArray.size == 3 }.map { it.jsonArray[1].jsonPrimitive.content }
            assertEquals(count, txs.size, file)
            txs.forEach { assertEquals(it, Hex.encode(Transaction.write(Transaction.read(it))), it) }
        }
    }
}
