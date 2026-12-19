// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.io.ByteArrayInput
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.vendortest.kotlintest.*

class TaprootTestsCommon {
    @Test
    fun `taproot SIGHASH_SINGLE without corresponding output is rejected`() {
        val prevTxHash = TxHash("0000000000000000000000000000000000000000000000000000000000000001")
        val tx = Transaction(
            2,
            listOf(
                TxIn(OutPoint(prevTxHash, 0), ByteVector.empty, TxIn.SEQUENCE_FINAL),
                TxIn(OutPoint(prevTxHash, 1), ByteVector.empty, TxIn.SEQUENCE_FINAL),
                TxIn(OutPoint(prevTxHash, 2), ByteVector.empty, TxIn.SEQUENCE_FINAL),
            ),
            listOf(TxOut(50_000.sat(), ByteVector("76a91489abcdefabbaabbaabbaabbaabbaabbaabbaabba88ac"))),
            0
        )
        val inputs = List(3) { TxOut(50_000.sat(), ByteVector("76a91489abcdefabbaabbaabbaabbaabbaabbaabbaabba88ac")) }

        val exception = assertFailsWith<IllegalArgumentException> {
           tx. hashForSigningSchnorr(2, SpentOutputs(inputs), SigHash.SIGHASH_SINGLE, SigVersion.SIGVERSION_TAPROOT)
        }
        assertContains(exception.message ?: "", "corresponding output")
    }

    @Test
    fun `parse and validate huge transaction enabled by OP_SUCCESSx`() {
        // construct large taproot tx: 73be398c4bdc43709db7398106609eea2a7841aaf3a4fa2000dc18184faa2a7e
        // this is the tx that broke btcd/lnd: https://github.com/btcsuite/btcd/issues/1906
        val parentTx = Transaction.read(
            "0200000000010219d3bdb21c713911fe18cf2dbe8dde9e85c2bdde76139a30c725a7f0115a983b0100000000fdffffffb9da566f902363594ce178f8b32e92a45fec5860e1121aae58b15178fbd3fb670000000000fdffffff019f313800000000002251209bb9efbddf9d70afd3ac2cef011747236bdf90832a78b08f57d1139f07aa9185024730440220146d18445bd3fb00f5140e4ef886cff7b432c55911730483a202abfe8ca43880022074e143eec20286df9ab06194a638dbbdaa7ef3001c252f9b83c8270a608ce04a01210349e84631e7d206600f72fc30d43fa9004171c5d314ea9f88e92687394b2560f3024730440220140c1888004c649a7ca4135bc9e4fe10fd4bf30264126a248ad9c5c762a387e702204de3da8bf5304abe05fba690a91eed2cab59444592be520640280ee7f1b5467401210290d5dab3b51ae9293d07ace66bdfa6bbaa5f398d1a5464b2ede4d41104aae97e00000000"
        )
        val count = 500001
        val tx = Transaction(
            version = 2L,
            txIn = listOf(TxIn(OutPoint(parentTx, 0), sequence = 0xffffffff)),
            txOut = listOf(TxOut(amount = 0L.toSatoshi(), publicKeyScript = Hex.decode("6a24796f75276c6c2072756e20636c6e2e20616e6420796f75276c6c2062652068617070792e"))),
            lockTime = 0L
        )
        val sig = ByteVector("c11dae61a4a8f841952be3a511502d4f56e889ffa0685aa0098773ea2d4309f624")
        val opSuccess = ByteVector("0x50") // OP_RESERVED
        val stack = Array(count) { ByteVector("") }.toList()
        val witness = ScriptWitness(stack + opSuccess + sig) // must not exceed available Java heap space
        val tx2 = tx.updateWitness(0, witness) //, op, sig)
        assertEquals(count + 2, tx2.txIn[0].witness.stack.size)
        assertEquals(TxId("73be398c4bdc43709db7398106609eea2a7841aaf3a4fa2000dc18184faa2a7e"), tx.txid)

        assertFails {
            // invalid and not relayed by nodes with default policy settings because of OP_SUCCESSx in the script
            tx2.correctlySpends(parentTx, ScriptFlags.STANDARD_SCRIPT_VERIFY_FLAGS)
        }
        // block validation deactivates the policy which rejects this transactions
        tx2.correctlySpends(parentTx, ScriptFlags.STANDARD_SCRIPT_VERIFY_FLAGS xor ScriptFlags.SCRIPT_VERIFY_DISCOURAGE_OP_SUCCESS)

        // check that we can also deserialize this tx and get the same result
        val tx3 = Transaction.read(Transaction.write(tx2))
        assertContentEquals(Transaction.write(tx2), Transaction.write(tx3))
    }

    @Test
    fun `serialize script tree -- reference test`() {
        val encoded = "02c02220736e572900fe1252589a2143c8f3c79f71a0412d2353af755e9701c782694a02ac02c02220631c5f3b5832b8fbdebfb19704ceeb323c21f40f7a24f43d68ef0cc26b125969ac01c0222044faa49a0338de488c8dfffecdfb6f329f380bd566ef20c8df6d813eab1c4273ac"
        val tree = ScriptTree.read(ByteArrayInput(Hex.decode(encoded)))
        val leaves = listOf(
            ScriptTree.Leaf("20736e572900fe1252589a2143c8f3c79f71a0412d2353af755e9701c782694a02ac", 0xc0),
            ScriptTree.Leaf("20631c5f3b5832b8fbdebfb19704ceeb323c21f40f7a24f43d68ef0cc26b125969ac", 0xc0),
            ScriptTree.Leaf("2044faa49a0338de488c8dfffecdfb6f329f380bd566ef20c8df6d813eab1c4273ac", 0xc0),
        )
        assertEquals(
            ScriptTree.Branch(
                ScriptTree.Branch(
                    leaves[0],
                    leaves[1],
                ),
                leaves[2]
            ), tree
        )
        // We're able to find leaves in that script tree.
        leaves.forEach { l ->
            assertEquals(l, tree.findScript(l.script))
            assertEquals(l, tree.findScript(l.hash()))
        }
        assertNull(tree.findScript(ByteVector.fromHex("deadbeef")))
    }

    @Test
    fun `serialize script trees`() {
        val random = kotlin.random.Random.Default

        fun randomLeaf(): ScriptTree.Leaf = ScriptTree.Leaf(random.nextBytes(random.nextInt(1, 8)).byteVector(), random.nextInt(255))

        fun randomTree(maxLevel: Int): ScriptTree = when {
            maxLevel == 0 -> randomLeaf()
            random.nextBoolean() -> randomLeaf()
            else -> ScriptTree.Branch(randomTree(maxLevel - 1), randomTree(maxLevel - 1))
        }

        fun serde(input: ScriptTree): ScriptTree {
            return ScriptTree.read(ByteArrayInput(input.write()))
        }

        (0 until 1000).forEach { _ ->
            val tree = randomTree(10)
            assertEquals(tree, serde(tree))
        }
    }
}
