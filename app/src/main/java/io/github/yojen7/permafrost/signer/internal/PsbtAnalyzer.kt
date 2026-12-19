package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtInput
import io.github.yojen7.permafrost.signer.PsbtOutput
import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.btc.psbt.*
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils

internal object PsbtAnalyzer {

    /**
     * Every input must spend a P2WPKH output named by its witness UTXO: only those can be sized for
     * the fee rate ([PsbtSizeCalculator]). Any other input is not estimated; the PSBT is refused.
     */
    fun unsupportedInputRefusal(psbt: Psbt): String? =
        if (psbt.inputs.all(PsbtSizeCalculator::isNativeSegwit)) null else UNSUPPORTED_INPUT_REFUSAL

    const val UNSUPPORTED_INPUT_REFUSAL =
        "This transaction spends an input that isn't native segwit (P2WPKH), or doesn't say what it " +
            "spends. Permafrost can size and check only native segwit inputs, so it doesn't sign this " +
            "transaction."

    internal fun getPsbtDetails(psbt: Psbt, isTestnet: Boolean = false): PsbtDetails? {
        return try {
            val chainHash = BitcoinUtils.getChainHash(isTestnet)
            val tx = psbt.global.tx

            val inputs = tx.txIn.mapIndexed { index, txIn ->
                val input = psbt.inputs.getOrNull(index)
                PsbtInput(
                    address = input?.let { PsbtUtils.getInputScriptPubKey(it) }
                        ?.let { PsbtUtils.describeScript(it, chainHash) } ?: "Unknown",
                    prevTxHash = txIn.outPoint.txid.toString(),
                    prevTxIndex = txIn.outPoint.index.toInt(),
                    value = PsbtUtils.getInputValue(input)
                )
            }

            val outputs = tx.txOut.map { txOut ->
                PsbtOutput(
                    address = PsbtUtils.extractAddressFromOutput(txOut, chainHash),
                    value = txOut.amount.toLong()
                )
            }

            // Summed as the signer sums them, null past 21 million BTC, where `sumOf` would wrap to an
            // ordinary-looking total and fee
            val totalInput = TransactionValidity.moneyTotal(inputs.map { it.value })
            val totalOutput = TransactionValidity.moneyTotal(outputs.map { it.value })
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
                lockTime = tx.lockTime
            )
        } catch (_: Exception) {
            null
        }
    }
}
