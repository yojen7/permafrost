// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0

// Modified for Permafrost: the script builders only tests use, taken out of Script; see ABSORBED.md

package io.github.yojen7.permafrost.btc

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
