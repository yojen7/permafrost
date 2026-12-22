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
        /** The names Core's scripts use, for the bytes 0x61 (OP_NOP) to 0xb9 (OP_NOP10) in order, and 0x50. */
        private val opcodes: Map<String, Int> = (
            "NOP VER IF NOTIF VERIF VERNOTIF ELSE ENDIF VERIFY RETURN TOALTSTACK FROMALTSTACK 2DROP 2DUP 3DUP " +
            "2OVER 2ROT 2SWAP IFDUP DEPTH DROP DUP NIP OVER PICK ROLL ROT SWAP TUCK CAT SUBSTR LEFT RIGHT SIZE " +
            "INVERT AND OR XOR EQUAL EQUALVERIFY RESERVED1 RESERVED2 1ADD 1SUB 2MUL 2DIV NEGATE ABS NOT 0NOTEQUAL " +
            "ADD SUB MUL DIV MOD LSHIFT RSHIFT BOOLAND BOOLOR NUMEQUAL NUMEQUALVERIFY NUMNOTEQUAL LESSTHAN " +
            "GREATERTHAN LESSTHANOREQUAL GREATERTHANOREQUAL MIN MAX WITHIN RIPEMD160 SHA1 SHA256 HASH160 HASH256 " +
            "CODESEPARATOR CHECKSIG CHECKSIGVERIFY CHECKMULTISIG CHECKMULTISIGVERIFY NOP1 CHECKLOCKTIMEVERIFY " +
            "CHECKSEQUENCEVERIFY NOP4 NOP5 NOP6 NOP7 NOP8 NOP9 NOP10"
        ).split(' ').mapIndexed { i, name -> name to 0x61 + i }.toMap() + ("RESERVED" to 0x50)

        fun parseFromText(input: String): ByteArray {
            fun parseInternal(tokens: List<String>, acc: ByteArray = ByteArray(0)): ByteArray {
                return if (tokens.isEmpty()) acc else {
                    val head = tokens.first()
                    val tail = tokens.drop(1)
                    when {
                        head.matches(Regex("^-?[0-9]*$")) -> {
                            when {
                                head.toLong() == -1L -> parseInternal(tail, acc + 0x4f.toByte())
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
                        opcodes.containsKey(head) -> parseInternal(tail, acc + opcodes.getValue(head).toByte())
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
