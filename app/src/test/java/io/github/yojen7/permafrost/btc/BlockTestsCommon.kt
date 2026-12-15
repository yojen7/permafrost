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

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.io.ByteArrayInput
import io.github.yojen7.permafrost.vendortest.kotlintest.*

class BlockTestsCommon {
    private val blockData = TestHelpers.readResourceAsByteArray("block1.dat")

    @Test
    fun `read block transaction scripts`() {
        val input = ByteArrayInput(blockData)
        assertEquals(80, input.read(ByteArray(80), 0, 80))
        val txCount = BtcSerializer.varint(input).toInt()
        val transactions = (0 until txCount).map { Transaction.read(input) }
        assertEquals(0, input.availableBytes)

        var scripts = 0
        for (tx in transactions) {
            for (txin in tx.txIn) {
                if (!OutPoint.isCoinbase(txin.outPoint)) {
                    assertEquals(txin.signatureScript, Script.write(Script.parse(txin.signatureScript)).byteVector())
                    scripts++
                }
            }
            for (txout in tx.txOut) {
                assertEquals(txout.publicKeyScript, Script.write(Script.parse(txout.publicKeyScript)).byteVector())
                scripts++
            }
        }
        assertTrue(scripts > 0)
    }

    @Test
    fun `genesis block hashes`() {
        val hashes = listOf(
            Block.LivenetGenesisBlock to "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f",
            Block.Testnet3GenesisBlock to "000000000933ea01ad0ee984209779baaec3ced90fa3f408719526f8d77f4943",
            Block.Testnet4GenesisBlock to "00000000da84f2bafbbc53dee25a72ae507ff4914b867c565be350b0da8bf043",
            Block.RegtestGenesisBlock to "0f9188f13cb7b2c71f2a335e3a4fc328bf5beb436012afca590b1a11466e2206",
            Block.SignetGenesisBlock to "00000008819873e925422c1ff0f99f7cc9bbb232af63a077a480a3633bee1ef6",
        )
        hashes.forEach { (block, id) -> assertEquals(id, block.blockId.toString()) }
    }

    @Test
    fun `transaction merkle tree hashes`() {
        val txIds = listOf(
            ByteVector32("677c5545203f1c91b26b6a50536affdbaa54b108d494c8914f0e3e4a54f56f42"),
            ByteVector32("380545da8594ac4e7ce7db07fa1e8e7c0246429b4e1f63e8d421c384e6e4dfd9"),
            ByteVector32("aa882a5c1e057d7b9f2087dd2732799ff99fc6888510844e35cb80cd9b761a6a"),
            ByteVector32("b2dd988e75e4c368a333c557fd041c8faf3d2ba22274c4885c72f83f9a9fd0da"),
            ByteVector32("d2541ddfb40e7c70ac3c08821304807be843add33e0053a5f3186cc009387502"),
            ByteVector32("dab0f7e87567268ad0ec62158d9f7891b5191fc3ec3dc9b8b34958b95fee8226"),
            ByteVector32("ca8823ff4e3ca15eb20cda3ecb74ee65c6c0190a748f89637aa4509913927c1a"),
            ByteVector32("45de35e1b594f1b8baf4574a3eb3321b890c199a3dfdd0ccbca33160af0502c8"),
        )
        val parents = listOf(
            ByteVector32("9d264d87791e6fab369f676dcaac3230686a2d1a2d1f5f9420ef0504d4966658"),
            ByteVector32("5f0e0f5d0debf87f4c3f49ce940ab301ec2d7c7197a425403588e7c8e98f24f8"),
            ByteVector32("4a4be1b946fc09b79ac14690b6857887299f6717cd1045918d419b3e9f123bce"),
            ByteVector32("d8b41f8c74451aa81c4a732a6a7c1532113cf17bb64990e66fde3f2f9e7ee9e9"),
        )
        parents.forEachIndexed { i, h -> assertContentEquals(h.bytes, Crypto.hash256(txIds[2 * i].toByteArray() + txIds[2 * i + 1].toByteArray())) }
        val grandParents = listOf(
            ByteVector32("00b1adde6495559962cc1c6956ee7d1a44dee99a3bd5050be5e952e0c05fcb98"),
            ByteVector32("c0ccfa8328a42684ec02ff66a73d6efa1fc054bc439ee42fe76103a4369efcb0"),
        )
        grandParents.forEachIndexed { i, h -> assertContentEquals(h.bytes, Crypto.hash256(parents[2 * i].toByteArray() + parents[2 * i + 1].toByteArray())) }
        val root = ByteVector32("b6d2fa4051be265e682028e4dab1574375bb971a9ad86fde30dbfbca64ea20ab")
        assertContentEquals(root.bytes, Crypto.hash256(grandParents[0].toByteArray() + grandParents[1].toByteArray()))
    }
}
