// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.io.ByteArrayInput
import io.github.yojen7.permafrost.btc.io.ByteArrayOutput
import io.github.yojen7.permafrost.btc.io.Input
import io.github.yojen7.permafrost.btc.io.Output
import io.github.yojen7.permafrost.secp256k1.Hex
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic

public object Script {
    public const val MAX_SCRIPT_ELEMENT_SIZE: Int = 520

    public const val LOCKTIME_THRESHOLD: Long = 500000000L

    public fun scriptIterator(script: ByteArray): Iterator<ScriptElt> = scriptIterator(ByteArrayInput(script))

    public fun scriptIterator(input: Input): Iterator<ScriptElt> {
        return object : Iterator<ScriptElt> {

            override fun hasNext(): Boolean = input.availableBytes > 0

            override fun next(): ScriptElt {
                val code = input.read()
                return when {
                    code == 0 -> OP_0
                    code in 1 until 0x4c -> OP_PUSHDATA(BtcSerializer.bytes(input, code), code)
                    code == 0x4c -> OP_PUSHDATA(BtcSerializer.bytes(input, BtcSerializer.uint8(input).toInt()), 0x4c)
                    code == 0x4d -> OP_PUSHDATA(BtcSerializer.bytes(input, BtcSerializer.uint16(input).toInt()), 0x4d)
                    code == 0x4e -> OP_PUSHDATA(BtcSerializer.bytes(input, BtcSerializer.uint32(input).toLong()), 0x4e)
                    ScriptEltMapping.code2elt.containsKey(code) -> ScriptEltMapping.code2elt.getValue(code)
                    else -> OP_INVALID(code)
                }
            }
        }
    }

    @JvmStatic
    public fun parse(input: Input): List<ScriptElt> = scriptIterator(input).asSequence().toList()

    @JvmStatic
    public fun parse(blob: ByteArray): List<ScriptElt> = parse(ByteArrayInput(blob))

    @JvmStatic
    public fun parse(blob: ByteVector): List<ScriptElt> = parse(blob.toByteArray())

    @JvmStatic
    public fun parse(hex: String): List<ScriptElt> = parse(Hex.decode(hex))

    @JvmStatic
    public fun write(script: List<ScriptElt>, out: Output) {
        script.forEach { head ->
            when (head) {
                is OP_PUSHDATA -> {
                    when {
                        head.code < 0x4c -> {
                            require(head.data.size() == head.code)
                            out.write(head.data.size())
                        }

                        head.code == 0x4c -> {
                            require(head.data.size() <= 0xff)
                            BtcSerializer.writeUInt8(0x4Cu, out)
                            BtcSerializer.writeUInt8(head.data.size().toUByte(), out)
                        }

                        head.code == 0x4d -> {
                            require(head.data.size() <= 0xffff)
                            BtcSerializer.writeUInt8(0x4Du, out)
                            BtcSerializer.writeUInt16(head.data.size().toUShort(), out)
                        }

                        head.code == 0x4e -> {
                            require(head.data.size() <= 0xffffffff)
                            BtcSerializer.writeUInt8(0x4Eu, out)
                            BtcSerializer.writeUInt32(head.data.size().toUInt(), out)
                        }

                        else -> error("invalid OP_PUSHADATA opcode ${head.code}")
                    }
                    out.write(head.data.bytes, head.data.offset, head.data.size())
                }

                else -> {
                    out.write(head.code)
                }
            }
        }
    }

    @JvmStatic
    public fun write(script: List<ScriptElt>): ByteArray {
        val out = ByteArrayOutput()
        write(script, out)
        return out.toByteArray()
    }

    @JvmStatic
    public fun isPayToScript(script: ByteArray): Boolean =
        script.size == 23 && script[0] == OP_HASH160.code.toByte() && script[1] == 0x14.toByte() && script[22] == OP_EQUAL.code.toByte()

    @JvmStatic
    public fun isNativeWitnessScript(script: List<ScriptElt>): Boolean = when {
        script.size != 2 -> false
        !setOf(OP_0, OP_1, OP_2, OP_3, OP_4, OP_5, OP_6, OP_7, OP_8, OP_9, OP_10, OP_11, OP_12, OP_13, OP_14, OP_15, OP_16).contains(script[0]) -> false
        else -> when (val program = script[1]) {
            is OP_PUSHDATA -> program.opCode == program.data.size() && program.data.size() in 2..40
            else -> false
        }
    }

    @JvmStatic
    public fun isNativeWitnessScript(script: ByteVector): Boolean = runCatching { parse(script) }.map { isNativeWitnessScript(it) }.getOrDefault(false)

    @JvmStatic
    public fun isPay2pkh(script: List<ScriptElt>): Boolean {
        return when {
            script.size == 5 && script[0] == OP_DUP && script[1] == OP_HASH160 && script[2].pushSize() == 20 && script[3] == OP_EQUALVERIFY && script[4] == OP_CHECKSIG -> true
            else -> false
        }
    }

    @JvmStatic
    public fun isPay2pkh(script: ByteArray): Boolean =
        script.size == 25 && script[0] == OP_DUP.code.toByte() && script[1] == OP_HASH160.code.toByte() && script[2] == 0x14.toByte() &&
                script[23] == OP_EQUALVERIFY.code.toByte() && script[24] == OP_CHECKSIG.code.toByte()

    @JvmStatic
    public fun isPay2sh(script: List<ScriptElt>): Boolean {
        return when {
            script.size == 3 && script[0] == OP_HASH160 && script[1].pushSize() == 20 && script[2] == OP_EQUAL -> true
            else -> false
        }
    }

    @JvmStatic
    public fun isPay2sh(script: ByteArray): Boolean = isPayToScript(script)

    @JvmStatic
    public fun isPay2wpkh(script: List<ScriptElt>): Boolean {
        return when {
            script.size == 2 && script[0] == OP_0 && script[1].pushSize() == 20 -> true
            else -> false
        }
    }

    @JvmStatic
    public fun isPay2wpkh(script: ByteArray): Boolean =
        script.size == 22 && script[0] == OP_0.code.toByte() && script[1] == 0x14.toByte()

    @JvmStatic
    public fun isPay2wsh(script: List<ScriptElt>): Boolean {
        return when {
            script.size == 2 && script[0] == OP_0 && script[1].pushSize() == 32 -> true
            else -> false
        }
    }

    @JvmStatic
    public fun isPay2wsh(script: ByteArray): Boolean =
        script.size == 34 && script[0] == OP_0.code.toByte() && script[1] == 0x20.toByte()

    @JvmStatic
    public fun pay2pkh(pubKeyHash: ByteArray): List<ScriptElt> {
        require(pubKeyHash.size == 20) { "pubkey hash length must be 20 bytes" }
        return listOf(OP_DUP, OP_HASH160, OP_PUSHDATA(pubKeyHash), OP_EQUALVERIFY, OP_CHECKSIG)
    }

    @JvmStatic
    public fun pay2pkh(pubKey: PublicKey): List<ScriptElt> = pay2pkh(pubKey.hash160())

    @JvmStatic
    public fun pay2wpkh(pubKeyHash: ByteArray): List<ScriptElt> {
        require(pubKeyHash.size == 20) { "pubkey hash length must be 20 bytes" }
        return listOf(OP_0, OP_PUSHDATA(pubKeyHash))
    }

    @JvmStatic
    public fun pay2wpkh(pubKey: PublicKey): List<ScriptElt> = pay2wpkh(pubKey.hash160())

    /** Standard P2A (pay-to-anchor) output. */
    @JvmField
    public val pay2anchor: List<ScriptElt> = listOf(OP_1, OP_PUSHDATA(ByteVector("4e73")))

    /** An empty witness script is used to spend [pay2anchor] outputs. */
    @JvmField
    public val witnessPay2anchor: ScriptWitness = ScriptWitness.empty

}
