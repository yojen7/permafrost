package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.OP_0
import io.github.yojen7.permafrost.btc.OP_PUSHDATA
import io.github.yojen7.permafrost.btc.OP_RETURN
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.ScriptFlags
import io.github.yojen7.permafrost.btc.ScriptWitness
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.byteVector
import io.github.yojen7.permafrost.btc.correctlySpends
import io.github.yojen7.permafrost.btc.taggedHash
import io.github.yojen7.permafrost.btc.psbt.Psbt

/**
 * BIP-322's virtual transactions, built as vaultovich's `Bip322` built them (drongo's `Bip322.java`),
 * for the tests that show Permafrost refuses a message-signing request. The app has no BIP-322.
 */
internal object Bip322Fixture {

    /** `PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE` (0x09): the message a BIP-322 PSBT commits to. */
    const val PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE: Byte = 0x09

    /** `taggedHash("BIP0322-signed-message", message)`, committed to in [toSpend]'s scriptSig. */
    private fun messageHash(message: String): ByteVector32 = Crypto.taggedHash(message.encodeToByteArray(), "BIP0322-signed-message")

    /**
     * The virtual funding transaction: version 0, locktime 0, one input spending the null outpoint
     * with `scriptSig = OP_0 <messageHash>`, one zero-value output paying [outputScript].
     */
    fun toSpend(outputScript: ByteVector, message: String): Transaction {
        val scriptSig = Script.write(listOf(OP_0, OP_PUSHDATA(messageHash(message).toByteArray()))).byteVector()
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
     * for [toSpend]'s address and message: its witness, the partial signature and key, makes
     * `to_sign` spend `to_spend`'s output under the standard script flags, which is how BIP-322
     * verifies one.
     */
    fun verifies(signed: Psbt, toSpend: Transaction): Boolean {
        val (publicKey, signature) = signed.inputs[0].partialSigs.entries.singleOrNull() ?: return false
        val tx = signed.global.tx.updateWitness(0, ScriptWitness(listOf(signature, publicKey.value)))
        return runCatching {
            tx.correctlySpends(mapOf(tx.txIn[0].outPoint to toSpend.txOut[0]), ScriptFlags.STANDARD_SCRIPT_VERIFY_FLAGS)
        }.isSuccess
    }
}
