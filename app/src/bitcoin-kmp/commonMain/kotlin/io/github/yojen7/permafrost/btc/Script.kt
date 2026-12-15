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
import io.github.yojen7.permafrost.btc.io.ByteArrayOutput
import io.github.yojen7.permafrost.btc.io.Input
import io.github.yojen7.permafrost.btc.io.Output
import io.github.yojen7.permafrost.secp256k1.Hex
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic

public object Script {
    public const val MAX_SCRIPT_SIZE: Int = 10000
    public const val MAX_SCRIPT_ELEMENT_SIZE: Int = 520
    public const val MAX_OPS_PER_SCRIPT: Int = 201
    public const val MAX_STACK_SIZE: Int = 1000

    /** The maximum number of witness stack items in a standard P2WSH script */
    public const val MAX_STANDARD_P2WSH_STACK_ITEMS: Int = 100

    /** The maximum size in bytes of each witness stack item in a standard P2WSH script */
    public const val MAX_STANDARD_P2WSH_STACK_ITEM_SIZE: Int = 80

    /** The maximum size in bytes of each witness stack item in a standard BIP 342 script (Taproot, leaf version 0xc0) */
    public const val MAX_STANDARD_TAPSCRIPT_STACK_ITEM_SIZE: Int = 80

    /** The maximum size in bytes of a standard witnessScript */
    public const val MAX_STANDARD_P2WSH_SCRIPT_SIZE: Int = 3600

    /** The maximum size of a standard ScriptSig */
    public const val MAX_STANDARD_SCRIPTSIG_SIZE: Int = 1650

    public const val LOCKTIME_THRESHOLD: Long = 500000000L
    public const val WITNESS_V0_SCRIPTHASH_SIZE: Int = 32
    public const val WITNESS_V0_KEYHASH_SIZE: Int = 20
    public const val WITNESS_V1_TAPROOT_SIZE: Int = 32
    public const val TAPROOT_LEAF_MASK: Int = 0xfe
    public const val TAPROOT_LEAF_TAPSCRIPT: Int = 0xc0

    // Tag for input annex. If there are at least two witness elements for a transaction input,
    // and the first byte of the last element is 0x50, this last element is called annex, and
    // has meanings independent of the script
    public const val ANNEX_TAG: Int = 0x50

    // Validation weight per passing signature (Tapscript only, see BIP 342).
    public const val VALIDATION_WEIGHT_PER_SIGOP_PASSED: Int = 50

    // How much weight budget is added to the witness size (Tapscript only, see BIP 342).
    public const val VALIDATION_WEIGHT_OFFSET: Int = 50

    public val True: ByteVector = ByteVector("01")
    public val False: ByteVector = ByteVector.empty

    public fun isOpSuccess(opcode: Int): Boolean {
        return opcode == 80 || opcode == 98 || (opcode in 126..129) ||
                (opcode in 131..134) || (opcode in 137..138) ||
                (opcode in 141..142) || (opcode in 149..153) ||
                (opcode in 187..254)
    }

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

    /**
     * parse a script from a input stream of binary data
     */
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
    public fun isUpgradableNop(op: ScriptElt): Boolean = when (op) {
        OP_NOP1, OP_NOP4, OP_NOP5, OP_NOP6, OP_NOP7, OP_NOP8, OP_NOP9, OP_NOP10 -> true
        else -> false
    }

    @JvmStatic
    public fun isSimpleValue(op: ScriptElt): Boolean = when (op) {
        OP_1NEGATE, OP_0, OP_1, OP_2, OP_3, OP_4, OP_5, OP_6, OP_7, OP_8, OP_9, OP_10, OP_11, OP_12, OP_13, OP_14, OP_15, OP_16 -> true
        else -> false
    }

    @JvmStatic
    public fun simpleValue(op: ScriptElt): Byte {
        require(isSimpleValue(op)) {}
        val value = if (op == OP_0) 0 else (op.code - 0x50)
        return value.toByte()
    }

    @JvmStatic
    public fun fromSimpleValue(value: Byte): ScriptElt = when (value.toInt()) {
        0 -> OP_0
        in -1..16 -> ScriptEltMapping.code2elt.getValue(value + 0x50)
        else -> throw IllegalArgumentException("cannot convert $value to a simple value operator")
    }

    @JvmStatic
    public fun isDisabled(op: ScriptElt): Boolean = when (op) {
        OP_CAT, OP_SUBSTR, OP_LEFT, OP_RIGHT, OP_INVERT, OP_AND, OP_OR, OP_XOR, OP_2MUL, OP_2DIV, OP_MUL, OP_MUL, OP_DIV, OP_MOD, OP_LSHIFT, OP_RSHIFT -> true
        else -> false
    }

    @JvmStatic
    public fun cost(op: ScriptElt): Int = when {
        op.code > OP_16.code -> 1
        else -> 0
    }

    @JvmStatic
    public fun encodeNumber(value: Long): ByteVector {
        if (value == 0L) return ByteVector.empty
        else {
            val result = arrayListOf<Byte>()
            val neg = value < 0
            var absvalue = if (neg) -value else value

            while (absvalue > 0) {
                result.add((absvalue and 0xff).toByte())
                absvalue = absvalue.shr(8)
            }

            //    - If the most significant byte is >= 0x80 and the value is positive, push a
            //    new zero-byte to make the significant byte < 0x80 again.

            //    - If the most significant byte is >= 0x80 and the value is negative, push a
            //    new 0x80 byte that will be popped off when converting to an integral.

            //    - If the most significant byte is < 0x80 and the value is negative, add
            //    0x80 to it, since it will be subtracted and interpreted as a negative when
            //    converting to an integral.

            if ((result.last().toInt() and 0x80) != 0) {
                result.add(if (neg) 0x80.toByte() else 0)
            } else if (neg) {
                result[result.lastIndex] = (result[result.lastIndex].toInt() or 0x80).toByte()
            }
            return result.toByteArray().byteVector()
        }
    }

    @JvmStatic
    public fun encodeNumber(value: Int): ByteVector = encodeNumber(value.toLong())

    @JvmStatic
    public fun decodeNumber(input: ByteArray, checkMinimalEncoding: Boolean, maximumSize: Int = 4): Long {
        return when {
            input.isEmpty() -> 0
            input.size > maximumSize -> throw RuntimeException("number cannot be encoded on more than $maximumSize bytes")
            else -> {
                if (checkMinimalEncoding) {
                    // Check that the number is encoded with the minimum possible
                    // number of bytes.
                    //
                    // If the most-significant-byte - excluding the sign bit - is zero
                    // then we're not minimal. Note how this test also rejects the
                    // negative-zero encoding, 0x80.
                    if ((input.last().toInt() and 0x7f) == 0) {
                        // One exception: if there's more than one byte and the most
                        // significant bit of the second-most-significant-byte is set
                        // it would conflict with the sign bit. An example of this case
                        // is +-255, which encode to 0xff00 and 0xff80 respectively.
                        // (big-endian).
                        if (input.size <= 1 || (input[input.size - 2].toInt() and 0x80) == 0) {
                            throw RuntimeException("non-minimally encoded script number")
                        }
                    }
                }
                var result = 0L
                for (i in 0..input.lastIndex) {
                    result = result or (input[i].toLong() and 0xffL).shl(8 * i)
                }

                // If the input vector's most significant byte is 0x80, remove it from
                // the result's msb and return a negative.
                if ((input.last().toInt() and 0x80) != 0)
                    -(result and (0x80L.shl(8 * (input.size - 1))).inv())
                else
                    result
            }
        }
    }

    @JvmStatic
    public fun decodeNumber(input: ByteVector, checkMinimalEncoding: Boolean, maximumSize: Int = 4): Long =
        decodeNumber(input.toByteArray(), checkMinimalEncoding, maximumSize)

    @JvmStatic
    public fun isPushOnly(script: List<ScriptElt>): Boolean = !script.any {
        when {
            isSimpleValue(it) -> false
            it is OP_PUSHDATA -> false
            else -> true
        }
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

    // A witness program is any valid script that consists of a 1-byte push opcode followed by a data push between 2 and 40 bytes.
    internal fun isWitnessProgram(script: ByteArray): Pair<Int, ByteArray>? = when {
        script.size !in 4..42 -> null
        script[0].toInt() != OP_0.code && (script[0].toInt() < OP_1.code || script[0].toInt() > OP_16.code) -> null
        script[1].toInt() + 2 == script.size -> {
            val version = when (script[0].toInt()) {
                OP_0.code -> 0
                else -> script[0].toInt() - 0x50
            }
            val program = script.copyOfRange(2, script.size)
            version to program
        }

        else -> null
    }

    @JvmStatic
    public fun getWitnessVersion(script: List<ScriptElt>): Int? = when {
        script.size != 2 -> null
        script[0] == OP_0 && (script[1].pushSize() == 20 || script[1].pushSize() == 32) -> 0
        isSimpleValue(script[0]) && simpleValue(script[0]) in 1..16 && script[1].let { it is OP_PUSHDATA && it.opCode == it.data.size() && it.data.size() in 2..40 } -> simpleValue(script[0]).toInt()
        else -> null
    }

    @JvmStatic
    public fun getWitnessVersion(script: ByteVector): Int? = runCatching { parse(script) }.map { getWitnessVersion(it) }.getOrDefault(null)

    /**
     * Creates a m-of-n multisig script.
     *
     * @param m       is the number of required signatures
     * @param pubkeys are the public keys signatures will be checked against (there should be at least as many public keys
     *                as required signatures)
     * @return a multisig redeem script
     */
    @JvmStatic
    public fun createMultiSigMofN(m: Int, pubkeys: List<PublicKey>): List<ScriptElt> {
        require(m in 1..16) { "number of required signatures is $m, should be between 1 and 16" }
        require(pubkeys.count() in 1..16) { "number of public keys is ${pubkeys.size}, should be between 1 and 16" }
        require(m <= pubkeys.count()) { "The required number of signatures shouldn't be greater than the number of public keys" }
        val op_m = ScriptEltMapping.code2elt.getValue(m + 0x50)
        // 1 -> OP_1, 2 -> OP_2, ... 16 -> OP_16
        val op_n = ScriptEltMapping.code2elt.getValue(pubkeys.count() + 0x50)
        return listOf(op_m) + pubkeys.map { OP_PUSHDATA(it) } + listOf(op_n, OP_CHECKMULTISIG)
    }

    /**
     * @param pubKeys are the public keys signatures will be checked against.
     * @param sigs    are the signatures for a subset of the public keys.
     * @return script witness for the pay-to-witness-script-hash script containing a multisig script.
     */
    @JvmStatic
    public fun witnessMultiSigMofN(pubKeys: List<PublicKey>, sigs: List<ByteVector>): ScriptWitness {
        val redeemScript = write(createMultiSigMofN(sigs.size, pubKeys))
        return ScriptWitness(listOf(ByteVector.empty) + sigs + listOf(ByteVector(redeemScript)))
    }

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
    public fun isPay2tr(script: List<ScriptElt>): Boolean {
        return when {
            script.size == 2 && script[0] == OP_1 && script[1].pushSize() == 32 -> true
            else -> false
        }
    }

    @JvmStatic
    public fun isPay2tr(script: ByteArray): Boolean =
        script.size == 34 && script[0] == OP_1.code.toByte() && script[1] == 0x20.toByte()

    @JvmStatic
    public fun isPay2tr(script: ByteVector): Boolean = isPay2tr(script.toByteArray())

    @JvmStatic
    public fun isPay2Anchor(script: List<ScriptElt>): Boolean = script == pay2anchor

    @JvmStatic
    public fun isPay2Anchor(script: ByteArray): Boolean = script.contentEquals(write(pay2anchor))

    @JvmStatic
    public fun isPay2Anchor(script: ByteVector): Boolean = script.contentEquals(write(pay2anchor))

    @JvmStatic
    public fun pay2trOutputKey(script: List<ScriptElt>): XonlyPublicKey? {
        return when {
            !isPay2tr(script) -> null
            else -> XonlyPublicKey(ByteVector32((script[1] as OP_PUSHDATA).data))
        }
    }

    @JvmStatic
    public fun pay2trOutputKey(script: ByteArray): XonlyPublicKey? = runCatching { parse(script) }.map { pay2trOutputKey(it) }.getOrNull()

    @JvmStatic
    public fun pay2trOutputKey(script: ByteVector): XonlyPublicKey? = pay2trOutputKey(script.toByteArray())

    /**
     * @param pubKeyHash public key hash
     * @return a pay-to-public-key-hash script
     */
    @JvmStatic
    public fun pay2pkh(pubKeyHash: ByteArray): List<ScriptElt> {
        require(pubKeyHash.size == 20) { "pubkey hash length must be 20 bytes" }
        return listOf(OP_DUP, OP_HASH160, OP_PUSHDATA(pubKeyHash), OP_EQUALVERIFY, OP_CHECKSIG)
    }

    /**
     * @param pubKey public key
     * @return a pay-to-public-key-hash script
     */
    @JvmStatic
    public fun pay2pkh(pubKey: PublicKey): List<ScriptElt> = pay2pkh(pubKey.hash160())

    /**
     * @param script bitcoin script
     * @return a pay-to-script script
     */
    @JvmStatic
    public fun pay2sh(script: List<ScriptElt>): List<ScriptElt> = pay2sh(write(script))

    /**
     * @param script bitcoin script
     * @return a pay-to-script script
     */
    @JvmStatic
    public fun pay2sh(script: ByteArray): List<ScriptElt> = listOf(OP_HASH160, OP_PUSHDATA(Crypto.hash160(script)), OP_EQUAL)

    /**
     * @param script bitcoin script
     * @return a pay-to-witness-script script
     */
    @JvmStatic
    public fun pay2wsh(script: List<ScriptElt>): List<ScriptElt> = pay2wsh(write(script))

    /**
     * @param script bitcoin script
     * @return a pay-to-witness-script script
     */
    @JvmStatic
    public fun pay2wsh(script: ByteArray): List<ScriptElt> = listOf(OP_0, OP_PUSHDATA(Crypto.sha256(script)))

    /**
     * @param script bitcoin script
     * @return a pay-to-witness-script script
     */
    @JvmStatic
    public fun pay2wsh(script: ByteVector): List<ScriptElt> = pay2wsh(script.toByteArray())

    /**
     * @param pubKeyHash public key hash
     * @return a pay-to-witness-public-key-hash script
     */
    @JvmStatic
    public fun pay2wpkh(pubKeyHash: ByteArray): List<ScriptElt> {
        require(pubKeyHash.size == 20) { "pubkey hash length must be 20 bytes" }
        return listOf(OP_0, OP_PUSHDATA(pubKeyHash))
    }

    /**
     * @param pubKey public key
     * @return a pay-to-witness-public-key-hash script
     */
    @JvmStatic
    public fun pay2wpkh(pubKey: PublicKey): List<ScriptElt> = pay2wpkh(pubKey.hash160())

    /**
     * @param pubKey public key
     * @param sig signature matching the public key
     * @return script witness for the corresponding pay-to-witness-public-key-hash script
     */
    @JvmStatic
    public fun witnessPay2wpkh(pubKey: PublicKey, sig: ByteVector): ScriptWitness = ScriptWitness(listOf(sig, pubKey.value))

    /** Standard P2A (pay-to-anchor) output. */
    @JvmField
    public val pay2anchor: List<ScriptElt> = listOf(OP_1, OP_PUSHDATA(ByteVector("4e73")))

    /** An empty witness script is used to spend [pay2anchor] outputs. */
    @JvmField
    public val witnessPay2anchor: ScriptWitness = ScriptWitness.empty

}
