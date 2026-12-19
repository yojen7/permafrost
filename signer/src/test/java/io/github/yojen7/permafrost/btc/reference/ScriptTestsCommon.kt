// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc.reference

import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.vendortest.json.*
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertContentEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals

class ScriptTestsCommon {

    // The app parses every output script it shows: each of Core's scripts that parses must write back unchanged.
    @Test
    fun `reference client scripts parse and write back unchanged`() {
        var written = 0
        var unparsable = 0
        TestHelpers.readResourceAsJson("data/script_tests.json").jsonArray.filter { it.jsonArray.size >= 4 }.forEach { case ->
            val fields = case.jsonArray.let { if (it[0] is JsonArray) it.drop(1) else it }
            // scriptSig and scriptPubKey; #...# marks a taproot placeholder, not script text
            fields.take(2).map { it.jsonPrimitive.content }.filterNot { it.contains('#') }.forEach { text ->
                val bytes = parseFromText(text)
                val script = runCatching { Script.parse(bytes) }.getOrNull()
                if (script == null) unparsable++ else {
                    assertContentEquals(bytes, Script.write(script), text)
                    written++
                }
            }
        }
        assertEquals(2550, written)
        assertEquals(3, unparsable) // truncated pushes
    }

    companion object {
        fun parseFromText(input: String): ByteArray {
            fun parseInternal(tokens: List<String>, acc: ByteArray = ByteArray(0)): ByteArray {
                return if (tokens.isEmpty()) acc else {
                    val head = tokens.first()
                    val tail = tokens.drop(1)
                    when {
                        head.matches(Regex("^-?[0-9]*$")) -> {
                            when {
                                head.toLong() == -1L -> parseInternal(tail, acc + OP_1NEGATE.code.toByte())
                                head.toLong() == 0L -> parseInternal(tail, acc + OP_0.code.toByte())
                                head.toLong() in 1..16 -> {
                                    val byte = (OP_1.code - 1 + head.toInt()).toByte()
                                    val bytes = arrayOf(byte).toByteArray()
                                    parseInternal(tail, acc + bytes)
                                }
                                else -> {
                                    val bytes = Script.encodeNumber(head.toLong())
                                    parseInternal(tail, acc + Script.write(listOf(OP_PUSHDATA(bytes))))
                                }
                            }
                        }
                        ScriptEltMapping.name2code.containsKey(head) -> parseInternal(tail, acc + ScriptEltMapping.name2code.getValue(head).toByte())
                        head.startsWith("0x") -> {
                            parseInternal(tail, acc + Hex.decode(head))
                        }
                        head.startsWith("'") && head.endsWith("'") -> parseInternal(tail, acc + Script.write(listOf(OP_PUSHDATA(head.drop(1).dropLast(1).encodeToByteArray()))))
                        else -> {
                            throw IllegalArgumentException("cannot parse $head")
                        }
                    }
                }
            }

            try {
                val tokens = input.split(' ').filterNot { it.isEmpty() }.map { it.removePrefix("OP_") }.toList()
                return parseInternal(tokens)

            } catch (t: Throwable) {
                throw RuntimeException("cannot parse $input", t)
            }
        }
    }
}
