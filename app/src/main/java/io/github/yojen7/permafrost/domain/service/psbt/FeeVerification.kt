package io.github.yojen7.permafrost.domain.service.psbt

import io.github.yojen7.permafrost.data.model.InputSigningRefusal
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.Psbt

/**
 * Whether the fee shown for a PSBT is the fee its signatures can be spent with: the defence against
 * the BIP-143 fee attack (CVE-2020-14199), applied to the whole transaction rather than to the one
 * input being signed.
 *
 * A segwit v0 signature commits to the amount of its own input only, so the fee shown, worked out
 * from the amount every input declares, holds only if each of those amounts is proven. A
 * coordinator that lies about one coin's amount in one signing round and about the other's in a
 * second gets two signatures that combine into a valid transaction paying whatever the lies hid.
 * So a transaction of several inputs is signed only when *every* input carries a previous
 * transaction whose txid is the one its outpoint spends.
 *
 * A single input needs no such rule: its signature commits to the only amount there is.
 */
internal object FeeVerification {

    /**
     * A [InputSigningRefusal.MissingPreviousTransaction] for each input of [psbt] whose amount is not
     * proven. Empty for a single input, or when every amount is proven.
     */
    fun missingPreviousTransactions(psbt: Psbt): List<InputSigningRefusal> =
        unprovenInputs(psbt).map { InputSigningRefusal.MissingPreviousTransaction(it) }

    /**
     * Whether the fee worked out from the inputs' declared amounts can be shown as fact, i.e. no
     * signature of ours can end up in a transaction with a different fee: there is one input, or
     * every input proves its amount.
     */
    fun isFeeVerifiable(psbt: Psbt): Boolean = unprovenInputs(psbt).isEmpty()

    /** The inputs whose amount must be proven, there being several, but is not. */
    private fun unprovenInputs(psbt: Psbt): List<Int> {
        if (psbt.inputs.size < 2) return emptyList()
        return psbt.inputs.indices.filterNot { provesAmount(psbt, it) }
    }

    /**
     * Whether input [index] carries the previous transaction its outpoint spends, and the amount
     * shown for it (its witness UTXO, or output `outputIndex` of that transaction) is that output's.
     * The decoder already rejects a mismatch, but an [Input] can also be built in memory.
     */
    private fun provesAmount(psbt: Psbt, index: Int): Boolean {
        val input = psbt.inputs[index]
        val outPoint = psbt.global.tx.txIn[index].outPoint
        val prevTx = input.nonWitnessUtxo ?: return false
        if (prevTx.txid != outPoint.txid || outPoint.index !in 0L until prevTx.txOut.size) return false
        return when (input) {
            is Input.WitnessInput -> input.txOut == prevTx.txOut[outPoint.index.toInt()]
            is Input.NonWitnessInput -> input.outputIndex.toLong() == outPoint.index
            else -> false
        }
    }
}
