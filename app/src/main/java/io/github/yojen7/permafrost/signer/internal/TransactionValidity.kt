package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.Satoshi

/**
 * Transactions that can never be valid, so no signature is released for them. Signing one risks no
 * funds on its own, but the review would show a negative fee or none, and a careful signer won't sign
 * SIGHASH_ALL over a transaction that makes no sense.
 */
internal object TransactionValidity {

    private val MAX_MONEY = Satoshi.MAX_MONEY.sat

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
            "the outputs (${BitcoinUtils.formatSats(totalOut)}) are worth more than the inputs (${BitcoinUtils.formatSats(totalIn)})"
        } else {
            null
        }
    }

    /**
     * Null when the sum, or an amount, is outside 0 to 21 million BTC, the range consensus allows.
     * Checked term by term so it can't overflow: `sumOf` would wrap, and about 4,400 outputs of 21
     * million BTC each would add up to a negative total that passes the comparison with the inputs.
     */
    fun moneyTotal(amounts: List<Long>): Long? {
        var total = 0L
        for (amount in amounts) {
            if (amount !in 0..MAX_MONEY) return null
            total += amount  // Both terms are at most MAX_MONEY
            if (total > MAX_MONEY) return null
        }
        return total
    }
}
