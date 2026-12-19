// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.SigHash.SIGHASH_ALL
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertNull
import io.github.yojen7.permafrost.vendortest.kotlintest.assertTrue

class SegwitTestsCommon {
    val pversion = Protocol.PROTOCOL_VERSION

    @Test
    fun `tx serialization with witness`() {
        // see https://github.com/bitcoin/bips/blob/master/bip-0143.mediawiki#Example
        val bin =
            "01000000000102fff7f7881a8099afa6940d42d1e7f6362bec38171ea3edf433541db4e4ad969f00000000494830450221008b9d1dc26ba6a9cb62127b02742fa9d754cd3bebf337f7a55d114c8e5cdd30be022040529b194ba3f9281a99f2b1c0a19c0489bc22ede944ccf4ecbab4cc618ef3ed01eeffffffef51e1b804cc89d182d279655c3aa89e815b1b309fe287d9b2b55d57b90ec68a0100000000ffffffff02202cb206000000001976a9148280b37df378db99f66f85c95a783a76ac7a6d5988ac9093510d000000001976a9143bde42dbee7e4dbe6a21b2d50ce2f0167faa815988ac000247304402203609e17b84f6a7d30c80bfa610b5b4542f32a8a0d5447a12fb1366d7f01cc44a0220573a954c4518331561406f90300e8f3358f51928d43c212a8caed02de67eebee0121025476c2e83188368da1ff3e292e7acafcdb3566bb0ad253f62fc70f07aeee635711000000"
        val tx = Transaction.read(bin, Protocol.PROTOCOL_VERSION)

        assertEquals(
            tx.txIn.map { it.witness },
            listOf(
                ScriptWitness.empty,
                ScriptWitness(
                    listOf(
                        ByteVector("304402203609e17b84f6a7d30c80bfa610b5b4542f32a8a0d5447a12fb1366d7f01cc44a0220573a954c4518331561406f90300e8f3358f51928d43c212a8caed02de67eebee01"),
                        ByteVector("025476c2e83188368da1ff3e292e7acafcdb3566bb0ad253f62fc70f07aeee6357")
                    )
                )
            )
        )
        assertEquals(bin, Hex.encode(Transaction.write(tx, Protocol.PROTOCOL_VERSION)))
    }

    @Test
    fun `tx hash`() {
        val tx = Transaction.read(
            "0100000002fff7f7881a8099afa6940d42d1e7f6362bec38171ea3edf433541db4e4ad969f0000000000eeffffffef51e1b804cc89d182d279655c3aa89e815b1b309fe287d9b2b55d57b90ec68a0100000000ffffffff02202cb206000000001976a9148280b37df378db99f66f85c95a783a76ac7a6d5988ac9093510d000000001976a9143bde42dbee7e4dbe6a21b2d50ce2f0167faa815988ac11000000"
        )
        val hash = tx.hashForSigning(
            1,
            Hex.decode("76a9141d0f172a0ecb48aee1be1f2687d2963ae33f71a188ac"),
            SIGHASH_ALL,
            600000000L.toSatoshi(),
            1
        )
        assertEquals(Hex.encode(hash), "c37af31116d1b27caf68aae9e3ac82f1477929014d5b917657d0eb49478cb670")

        val priv = PrivateKey.fromHex("619c335025c7f4012e556c2a58b2506e30b8511b53ade95ea316fd8c3286feb901")
        val pub = priv.publicKey()
        val sig = Hex.decode("304402203609e17b84f6a7d30c80bfa610b5b4542f32a8a0d5447a12fb1366d7f01cc44a0220573a954c4518331561406f90300e8f3358f51928d43c212a8caed02de67eebee")
        assertTrue(Crypto.verifySignature(hash, Secp256k1.der2compact(sig).byteVector64(), pub))

        val sigScript = Hex.decode("4830450221008b9d1dc26ba6a9cb62127b02742fa9d754cd3bebf337f7a55d114c8e5cdd30be022040529b194ba3f9281a99f2b1c0a19c0489bc22ede944ccf4ecbab4cc618ef3ed01")
        val tx2 = tx.copy(txIn = listOf(
            tx.txIn[0].copy(signatureScript = ByteVector(sigScript)),
            tx.txIn[1].copy(witness = ScriptWitness(listOf(ByteVector(sig + SIGHASH_ALL.toByte()), pub.value))),
        ))
        val bin = Transaction.write(tx2, Protocol.PROTOCOL_VERSION)
        assertEquals(
            Hex.encode(bin),
            "01000000000102fff7f7881a8099afa6940d42d1e7f6362bec38171ea3edf433541db4e4ad969f00000000494830450221008b9d1dc26ba6a9cb62127b02742fa9d754cd3bebf337f7a55d114c8e5cdd30be022040529b194ba3f9281a99f2b1c0a19c0489bc22ede944ccf4ecbab4cc618ef3ed01eeffffffef51e1b804cc89d182d279655c3aa89e815b1b309fe287d9b2b55d57b90ec68a0100000000ffffffff02202cb206000000001976a9148280b37df378db99f66f85c95a783a76ac7a6d5988ac9093510d000000001976a9143bde42dbee7e4dbe6a21b2d50ce2f0167faa815988ac000247304402203609e17b84f6a7d30c80bfa610b5b4542f32a8a0d5447a12fb1366d7f01cc44a0220573a954c4518331561406f90300e8f3358f51928d43c212a8caed02de67eebee0121025476c2e83188368da1ff3e292e7acafcdb3566bb0ad253f62fc70f07aeee635711000000"
        )
    }

    @Test
    fun `segwit fixes tx malleability`() {
        val tx1 = Transaction.read(
            "010000000001011e0e457f710df0284a75773b5a8785bfde6f81ab6f5cbb81bbffdbd13c93cf3a0000000000ffffffff0180d54302000000001600140f66351d05269952302a607b4d6fb69517387a9702483045022100d1fe26c7e00b37b833c3973e7394d82d09934670e7d3995f6d8584dd7ef113930220700b4ce9195ddc086b0eaceb0cf7f7f1c89c8f6a5b1c11c7c8c02f4b3d0612ab012102edc343e7c422e94cca4c2a87a4f7ce54594c1b68682bbeefa130295e471ac01900000000",
            pversion
        )
        assertTrue(tx1.hasWitness)
        assertNull(tx1.txIn.find { it.signatureScript.size() > 0 })
        val tx2 = tx1.copy(txIn = tx1.txIn.map { it.copy(witness = ScriptWitness.empty) })
        assertTrue(tx2 != tx1)
        assertEquals(tx2.txid, tx1.txid)
    }
}
