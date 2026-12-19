package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.formatSats
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.signer.moneyTotal

/**
 * Transactions that can never be valid, so no signature is released for them. Signing one risks no
 * funds on its own, but the review would show a negative fee or none, and a careful signer won't sign
 * SIGHASH_ALL over a transaction that makes no sense.
 */
internal object TransactionValidity {

    /**
     * Worded for the user. No outputs is refused because consensus rejects it and every input would
     * go to fees. When an input declares no amount, only the output checks apply.
     */
    fun invalidReason(psbt: Psbt): String? {
        val tx = psbt.global.tx
        if (tx.txOut.isEmpty()) return "the transaction has no outputs"
        val totalOut = moneyTotal(tx.txOut.map { it.amount.toLong() })
            ?: return "the outputs add up to more than 21 million BTC"
        if (psbt.inputs.any { it.witnessUtxo == null && it.nonWitnessUtxo == null }) return null
        val amountsIn = runCatching { psbt.inputs.map { PsbtUtils.getInputValue(it) } }.getOrNull() ?: return null
        val totalIn = moneyTotal(amountsIn) ?: return "the inputs add up to more than 21 million BTC"
        return if (totalOut > totalIn) {
            "the outputs (${formatSats(totalOut)}) are worth more than the inputs (${formatSats(totalIn)})"
        } else {
            null
        }
    }
}
