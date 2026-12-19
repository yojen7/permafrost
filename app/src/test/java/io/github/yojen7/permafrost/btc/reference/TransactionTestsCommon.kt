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

    @Test
    fun `input and output weights`() {
        val publicKey1 = PublicKey.fromHex("03949633a194a43a310c5a593aada2f2d4a4e3c181880e2b396facfb2130a7f0b5")
        val publicKey2 = PublicKey.fromHex("02cf5642ac302c004f429b1d9334ac3f93f65ae4df2fb6bf23af3a848166afc662")
        val sig = ByteVector("f55bcf4c0650024f421bef9f47f9967fe3015b8ceeda8328185d0f2e73e8c30980e95282b1a73c8d30ceae3c40a9d6df952fd93ea027f6d2a41f6b21dcb1afbef37e81988e8f770cca")
        val txId = TxId("2f8dbf25b36aef3ab1c14c302e3d07fddd8a9d860126bc6a03e8533bb6a31cbe")

        val p2wpkhInputNoWitness = TxIn(OutPoint(txId, 3), ByteVector.empty, 0)
        val p2wpkhInputWithWitness = TxIn(OutPoint(txId, 3), ByteVector.empty, 0, ScriptWitness(listOf(sig, publicKey1.value)))
        // See https://bitcoin.stackexchange.com/questions/100159/what-is-the-size-and-weight-of-a-p2wpkh-input
        assertEquals(p2wpkhInputNoWitness.weight(), 164)
        assertEquals(p2wpkhInputWithWitness.weight(), 273)

        // This is similar to a lightning channel funding input.
        val p2wshInputWithWitness = TxIn(OutPoint(txId, 3), ByteVector.empty, 0, ScriptWitness(listOf(ByteVector.empty, sig, sig, ByteVector(Script.write(Script.createMultiSigMofN(2, listOf(publicKey1, publicKey2)))))))
        assertEquals(p2wshInputWithWitness.weight(), 386)

        val p2wpkhOutput = TxOut(Satoshi(150_000), Script.pay2wpkh(publicKey1))
        val p2wshOutput = TxOut(Satoshi(150_000), Script.pay2wsh(Script.createMultiSigMofN(1, listOf(publicKey1, publicKey2))))
        val p2trOutput = TxOut(Satoshi(150_000), listOf(OP_1, OP_PUSHDATA(XonlyPublicKey(publicKey1).value)))
        // See https://bitcoin.stackexchange.com/questions/66428/what-is-the-size-of-different-bitcoin-transaction-types
        assertEquals(p2wpkhOutput.weight(), 124)
        assertEquals(p2wshOutput.weight(), 172)
        assertEquals(p2trOutput.weight(), 172)
    }
}
