// Copyright 2026 gorunjinian
// SPDX-License-Identifier: Apache-2.0
// Carried from vaultovich 0.3.1 (bd8101a62a47ffdd480355fa4b8dd8e0163ea8f1), Bip322.kt; see NOTICE.

package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.ByteVector64
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.OP_0
import io.github.yojen7.permafrost.btc.OP_PUSHDATA
import io.github.yojen7.permafrost.btc.OP_RETURN
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.byteVector
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.secp256k1.Secp256k1

/**
 * BIP-322's virtual transactions, built as vaultovich's `Bip322` built them (drongo's `Bip322.java`),
 * for the tests that show Permafrost refuses a message-signing request. The app has no BIP-322.
 */
internal object Bip322Fixture {

    /** `PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE` (0x09): the message a BIP-322 PSBT commits to. */
    const val PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE: Byte = 0x09

    /** BIP-340's tagged hash of [message] with tag "BIP0322-signed-message", committed to in [toSpend]'s scriptSig. */
    private fun messageHash(message: String): ByteArray {
        val tag = Crypto.sha256("BIP0322-signed-message".encodeToByteArray())
        return Crypto.sha256(tag + tag + message.encodeToByteArray())
    }

    /**
     * The virtual funding transaction: version 0, locktime 0, one input spending the null outpoint
     * with `scriptSig = OP_0 <messageHash>`, one zero-value output paying [outputScript].
     */
    fun toSpend(outputScript: ByteVector, message: String): Transaction {
        val scriptSig = Script.write(listOf(OP_0, OP_PUSHDATA(messageHash(message)))).byteVector()
        return Transaction(
            version = 0,
            txIn = listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), scriptSig, 0L)),
            txOut = listOf(TxOut(Satoshi(0), outputScript)),
            lockTime = 0
        )
    }

    /**
     * The virtual transaction that is actually signed: version 0, locktime 0, one input spending
     * [toSpend]'s output 0 (sequence 0), one zero-value `OP_RETURN` output.
     */
    fun toSign(toSpend: Transaction): Transaction = Transaction(
        version = 0,
        txIn = listOf(TxIn(OutPoint(toSpend.txid, 0L), ByteVector.empty, 0L)),
        txOut = listOf(TxOut(Satoshi(0), Script.write(listOf(OP_RETURN)).byteVector())),
        lockTime = 0
    )

    /**
     * Whether input 0 of the signed message PSBT [signed] is a valid BIP-322 "simple" signature
     * for [toSpend]'s P2WPKH address and message: `to_sign` spends `to_spend`'s output, which pays
     * the signing key, and the signature verifies over that input's BIP-143 hash.
     */
    fun verifies(signed: Psbt, toSpend: Transaction): Boolean {
        val (publicKey, signature) = signed.inputs[0].partialSigs.entries.singleOrNull() ?: return false
        val tx = signed.global.tx
        val spent = toSpend.txOut[0]
        if (tx.txIn[0].outPoint != OutPoint(toSpend.txid, 0L) || spent.publicKeyScript != Script.write(Script.pay2wpkh(publicKey)).byteVector()) return false
        val der = signature.toByteArray()
        val hash = tx.hashForSigning(0, Script.pay2pkh(publicKey), der.last().toInt() and 0xff, spent.amount)
        return runCatching { Crypto.verifySignature(hash, ByteVector64(Secp256k1.der2compact(der.copyOfRange(0, der.size - 1))), publicKey) }
            .getOrDefault(false)
    }
}
