// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0

// Modified for Permafrost: the script builders only tests use, taken out of Script; see ABSORBED.md

package io.github.yojen7.permafrost.btc

// Opcodes the app has no name for: a script reads them as unknown, by their byte
val OP_RETURN: ScriptElt = OP_INVALID(0x6a)
val OP_CHECKMULTISIG: ScriptElt = OP_INVALID(0xae)

fun Script.createMultiSigMofN(m: Int, pubkeys: List<PublicKey>): List<ScriptElt> {
    require(m in 1..16 && pubkeys.size in 1..16 && m <= pubkeys.size)
    // 1 -> OP_1, 2 -> OP_2, ... 16 -> OP_16
    return listOf(ScriptEltMapping.code2elt.getValue(m + 0x50)) + pubkeys.map { OP_PUSHDATA(it) } +
        listOf(ScriptEltMapping.code2elt.getValue(pubkeys.size + 0x50), OP_CHECKMULTISIG)
}

fun Script.pay2sh(script: List<ScriptElt>): List<ScriptElt> = pay2sh(write(script))

fun Script.pay2sh(script: ByteArray): List<ScriptElt> = listOf(OP_HASH160, OP_PUSHDATA(Crypto.hash160(script)), OP_EQUAL)

fun Script.pay2wsh(script: List<ScriptElt>): List<ScriptElt> = pay2wsh(write(script))

fun Script.pay2wsh(script: ByteArray): List<ScriptElt> = listOf(OP_0, OP_PUSHDATA(Crypto.sha256(script)))

fun Script.pay2wsh(script: ByteVector): List<ScriptElt> = pay2wsh(script.toByteArray())

/** A script number as Bitcoin Core's CScriptNum serializes it: little-endian, with the sign in the top bit. */
fun Script.encodeNumber(value: Long): ByteVector {
    if (value == 0L) return ByteVector.empty
    val result = arrayListOf<Byte>()
    val neg = value < 0
    var absvalue = if (neg) -value else value
    while (absvalue > 0) {
        result.add((absvalue and 0xff).toByte())
        absvalue = absvalue.shr(8)
    }
    // A top bit already set needs one more byte to carry the sign; otherwise the sign goes in the top bit.
    if ((result.last().toInt() and 0x80) != 0) {
        result.add(if (neg) 0x80.toByte() else 0)
    } else if (neg) {
        result[result.lastIndex] = (result[result.lastIndex].toInt() or 0x80).toByte()
    }
    return result.toByteArray().byteVector()
}

// The matchers on raw bytes, written apart from the parsed ones the app uses, for the tests to hold those to
fun Script.isPay2pkh(script: ByteArray): Boolean =
    script.size == 25 && script[0] == OP_DUP.code.toByte() && script[1] == OP_HASH160.code.toByte() && script[2] == 0x14.toByte() &&
        script[23] == OP_EQUALVERIFY.code.toByte() && script[24] == OP_CHECKSIG.code.toByte()

fun Script.isPay2sh(script: ByteArray): Boolean = isPayToScript(script)

fun Script.isPay2wpkh(script: ByteArray): Boolean =
    script.size == 22 && script[0] == OP_0.code.toByte() && script[1] == 0x14.toByte()

fun Script.isPay2wsh(script: ByteArray): Boolean =
    script.size == 34 && script[0] == OP_0.code.toByte() && script[1] == 0x20.toByte()
