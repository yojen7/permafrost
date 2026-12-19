// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc.reference

import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.vendortest.json.*
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertNotNull

class BIP341TestsCommon {

    @Test
    fun `BIP341 reference tests -- script path spending`() {
        val tests = TestHelpers.readResourceAsJson("data/bip341_wallet_vectors.json").jsonObject["scriptPubKey"]!!
        tests.jsonArray.forEach { it ->
            val given = it.jsonObject["given"]!!.jsonObject
            val internalPubkey = XonlyPublicKey(ByteVector32.fromValidHex(given["internalPubkey"]!!.jsonPrimitive.content))
            val scriptTree = when (val json = it.jsonObject["given"]!!.jsonObject["scriptTree"]) {
                null, JsonNull -> null
                else -> scriptTreeFromJson(json)
            }

            val intermediary = it.jsonObject["intermediary"]!!.jsonObject
            val tweak = scriptTree?.hash()?.let { TaprootTweak.ScriptPathTweak(it) } ?: TaprootTweak.KeyPathTweak
            val (tweakedKey, _) = internalPubkey.outputKey(tweak)
            scriptTree?.let { assertEquals(ByteVector32(intermediary["merkleRoot"]!!.jsonPrimitive.content), it.hash()) }
            assertEquals(ByteVector32(intermediary["tweakedPubkey"]!!.jsonPrimitive.content), tweakedKey.value)

            val expected = it.jsonObject["expected"]!!.jsonObject
            val script = ScriptTest.pay2tr(internalPubkey, tweak)
            assertEquals(ByteVector(expected["scriptPubKey"]!!.jsonPrimitive.content), Script.write(script).byteVector())
            val bip350Address = Bech32.encodeWitnessAddress("bc", 1.toByte(), tweakedKey.value.toByteArray())
            assertEquals(expected["bip350Address"]!!.jsonPrimitive.content, bip350Address)

            when (expected["scriptPathControlBlocks"]) {
                null, JsonNull -> Unit
                else -> {
                    // When control blocks are provided, recompute them for each script tree leaf and check that they match.
                    assertNotNull(scriptTree)
                    val controlBlocks = expected["scriptPathControlBlocks"]!!.jsonArray.map { ByteVector.fromHex(it.jsonPrimitive.content) }

                    fun loop(tree: ScriptTree, acc: ArrayList<ScriptTree.Leaf>) {
                        when (tree) {
                            is ScriptTree.Leaf -> acc.add(tree)
                            is ScriptTree.Branch -> {
                                loop(tree.left, acc)
                                loop(tree.right, acc)
                            }
                        }
                    }
                    // traverse the tree from left to right and top to bottom, this is the order that is used in the reference tests
                    val leaves = ArrayList<ScriptTree.Leaf>()
                    loop(scriptTree, leaves)
                    controlBlocks.forEachIndexed { index, expectedControlBlock ->
                        val scriptLeaf = leaves[index]
                        assertNotNull(scriptLeaf)
                        val computedControlBlock = ScriptTest.ControlBlock.build(internalPubkey, scriptTree, scriptLeaf)
                        assertEquals(expectedControlBlock, computedControlBlock)
                    }
                }
            }
        }
    }

    companion object {
        private fun scriptLeafFromJson(json: JsonElement): Pair<Int, ScriptTree.Leaf> = json.jsonObject["id"]!!.jsonPrimitive.int to ScriptTree.Leaf(
            script = ByteVector.fromHex(json.jsonObject["script"]!!.jsonPrimitive.content),
            leafVersion = json.jsonObject["leafVersion"]!!.jsonPrimitive.int
        )

        fun scriptTreeFromJson(json: JsonElement): ScriptTree = when (json) {
            is JsonObject -> scriptLeafFromJson(json).second
            is JsonArray -> {
                require(json.size == 2) { "script tree must contain exactly two branches: $json" }
                ScriptTree.Branch(scriptTreeFromJson(json[0]), scriptTreeFromJson(json[1]))
            }
            else -> error("unexpected $json")
        }
    }
}
