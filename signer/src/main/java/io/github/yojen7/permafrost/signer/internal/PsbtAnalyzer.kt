package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtInput
import io.github.yojen7.permafrost.signer.PsbtOutput
import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.btc.psbt.*
import io.github.yojen7.permafrost.signer.chainHash
import io.github.yojen7.permafrost.signer.moneyTotal

internal object PsbtAnalyzer {

    /**
     * Every input must spend a P2WPKH output named by its witness UTXO: only those can be sized for
     * the fee rate ([PsbtSizeCalculator]). Any other input is not estimated; the PSBT is refused.
     */
    fun unsupportedInputRefusal(psbt: Psbt): String? =
        if (psbt.inputs.all(PsbtSizeCalculator::isNativeSegwit)) null else UNSUPPORTED_INPUT_REFUSAL

    const val UNSUPPORTED_INPUT_REFUSAL =
        "An input of this transaction isn't a native SegWit (P2WPKH) coin, or doesn't say which coin it " +
            "spends, so Permafrost can't check it. In Sparrow, spend only coins of the wallet you " +
            "exported from Permafrost, and export the PSBT again."

    internal fun getPsbtDetails(psbt: Psbt, isTestnet: Boolean = false): PsbtDetails? {
        return try {
            val chain = chainHash(isTestnet)
            val tx = psbt.global.tx

            val inputs = tx.txIn.mapIndexed { index, txIn ->
                val input = psbt.inputs.getOrNull(index)
                PsbtInput(
                    address = input?.let { PsbtUtils.getInputScriptPubKey(it) }
                        ?.let { PsbtUtils.describeScript(it, chain) } ?: "Unknown",
                    prevTxHash = txIn.outPoint.txid.toString(),
                    prevTxIndex = txIn.outPoint.index,
                    value = input?.takeIf { it.witnessUtxo != null || it.nonWitnessUtxo != null }
                        ?.let(PsbtUtils::getInputValue),
                    sequence = txIn.sequence,
                )
            }

            val outputs = tx.txOut.map { txOut ->
                PsbtOutput(
                    address = PsbtUtils.extractAddressFromOutput(txOut, chain),
                    value = txOut.amount.toLong()
                )
            }

            // Summed as the signer sums them, null past 21 million BTC, where `sumOf` would wrap to an
            // ordinary-looking total and fee
            val totalInput = moneyTotal(inputs.map { it.value ?: 0L })
            val totalOutput = moneyTotal(outputs.map { it.value })
            // Null when an input declares no amount, which would count as 0; inputs that all declare 0
            // (a BIP-322 message PSBT) give a fee of 0, not an unknown one
            val declaresEveryAmount = psbt.inputs.all { it.witnessUtxo != null || it.nonWitnessUtxo != null }
            val fee = if (psbt.inputs.isNotEmpty() && declaresEveryAmount && totalInput != null && totalOutput != null) {
                totalInput - totalOutput
            } else {
                null
            }
            val feeVerified = fee != null && FeeVerification.isFeeVerifiable(psbt)

            PsbtDetails(
                inputs = inputs,
                outputs = outputs,
                fee = fee,
                feeVerified = feeVerified,
                amountsInRange = totalInput != null && totalOutput != null,
                virtualSize = PsbtSizeCalculator.calculateVirtualSize(psbt, tx),
                lockTime = tx.lockTime,
                version = tx.version,
            )
        } catch (_: Exception) {
            null
        }
    }
}
