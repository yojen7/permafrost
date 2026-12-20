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
     * Why [psbt] can never be valid, worded for the user as a refusal of the whole transaction, or
     * null. No outputs is refused because consensus rejects it and every input would go to fees.
     * When an input declares no amount, only the output checks apply.
     */
    fun invalidReason(psbt: Psbt): String? =
        problem(psbt)?.let { "This transaction can never be valid: $it. Check it in Sparrow and make it again." }

    private fun problem(psbt: Psbt): String? {
        val tx = psbt.global.tx
        if (tx.txIn.isEmpty()) return "it has no inputs"
        if (tx.txOut.isEmpty()) return "it has no outputs"
        if (tx.txIn.map { it.outPoint }.toSet().size != tx.txIn.size) return "it spends the same coin more than once"
        if (tx.txIn.any { it.outPoint.isCoinbase }) return "it spends a coinbase outpoint"
        val totalOut = moneyTotal(tx.txOut.map { it.amount.toLong() }) ?: return INVALID_AMOUNTS
        if (psbt.inputs.any { it.witnessUtxo == null && it.nonWitnessUtxo == null }) return null
        val amountsIn = runCatching { psbt.inputs.map { PsbtUtils.getInputValue(it) } }.getOrNull() ?: return null
        val totalIn = moneyTotal(amountsIn) ?: return INVALID_AMOUNTS
        return if (totalOut > totalIn) {
            "its outputs (${formatSats(totalOut)}) add up to more than its inputs (${formatSats(totalIn)})"
        } else {
            null
        }
    }

    private const val INVALID_AMOUNTS = "an amount is negative or over 21 million BTC, or the total exceeds 21 million BTC"
}
