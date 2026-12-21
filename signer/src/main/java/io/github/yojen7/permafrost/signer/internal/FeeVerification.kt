package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.Psbt

/**
 * The defence against the BIP-143 fee attack (CVE-2020-14199), for the whole transaction. A segwit v0
 * signature commits to its own input's amount only, so a coordinator that lies about one coin's amount
 * in one signing round and about the other's in a second gets two signatures that combine into a
 * valid transaction paying whatever the lies hid. So a transaction of several inputs is signed only
 * when *every* input carries the previous transaction its outpoint spends. A single input needs no
 * such rule: its signature commits to the only amount there is. Sparrow omits previous transactions
 * for segwit wallets over QR, so demanding one there would refuse every ordinary spend for no gain.
 */
internal object FeeVerification {

    fun missingPreviousTransactions(psbt: Psbt): List<InputSigningRefusal> =
        unprovenInputs(psbt).map { InputSigningRefusal.MissingPreviousTransaction(it) }

    /** Whether the declared fee can be shown as fact: no signature of ours can be spent with another fee. */
    fun isFeeVerifiable(psbt: Psbt): Boolean = unprovenInputs(psbt).isEmpty()

    private fun unprovenInputs(psbt: Psbt): List<Int> {
        if (psbt.inputs.size < 2) return emptyList()
        return psbt.inputs.indices.filterNot { provesAmount(psbt, it) }
    }

    /** The decoder already rejects a mismatch, but an [Input] can also be built in memory. */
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
