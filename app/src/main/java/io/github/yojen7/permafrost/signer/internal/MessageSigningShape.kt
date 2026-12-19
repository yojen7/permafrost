package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.btc.OP_RETURN
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script

/**
 * The shape of a BIP-322 `to_sign` transaction, whose signature proves a message. The message is
 * committed to only through the input's previous txid; the PSBT's message field is optional, and
 * without it Sign PSBT would show a 0-sat self-send and sign a message the user never saw. So a PSBT
 * of this shape is refused, with its message field or without.
 */
internal object MessageSigningShape {

    const val REFUSAL = "This PSBT is shaped like a message-signing request (BIP-322), not a " +
        "transaction. Permafrost doesn't sign messages. Signing refused."

    /**
     * Version 0, which no relayed transaction has (Bitcoin Core's policy requires 1 or more); or only
     * zero-value OP_RETURN outputs and an input declaring 0 sat. The second covers BIP-322's full
     * format (any version, extra proof-of-funds inputs): its `to_spend` input still declares 0, as a
     * segwit signature commits to the amount. A spend pays somebody, or spends only coins worth
     * something, so it never matches.
     */
    fun matches(psbt: Psbt): Boolean {
        val tx = psbt.global.tx
        if (tx.version == 0L) return true
        val spendsAZeroValueInput = psbt.inputs.any { input ->
            (input.witnessUtxo != null || input.nonWitnessUtxo != null) &&
                runCatching { PsbtUtils.getInputValue(input) == 0L }.getOrDefault(false)
        }
        val paysNothing = tx.txOut.isNotEmpty() && tx.txOut.all { output ->
            output.amount == Satoshi(0) && output.publicKeyScript.toByteArray().firstOrNull() == OP_RETURN_BYTE
        }
        return spendsAZeroValueInput && paysNothing
    }

    private val OP_RETURN_BYTE = Script.write(listOf(OP_RETURN))[0]
}
