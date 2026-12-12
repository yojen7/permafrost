package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.metrovault.core.logging.AppLog
import com.gorunjinian.metrovault.data.model.PsbtDetails
import com.gorunjinian.metrovault.data.model.PsbtInput
import com.gorunjinian.metrovault.data.model.PsbtOutput
import com.gorunjinian.vaultovich.*
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils

/**
 * Handles PSBT analysis and details extraction for the review screen.
 */
internal object PsbtAnalyzer {
    private const val TAG = "PsbtAnalyzer"

    /**
     * Why Permafrost doesn't sign [psbt] because of an input it can't evaluate, or null. Every
     * input must spend a native segwit (P2WPKH) output named by its witness UTXO: only those can be
     * sized for the fee rate ([PsbtSizeCalculator]). Another signer's Taproot, multisig, legacy or
     * nested segwit input is not estimated; the PSBT is refused instead.
     */
    fun unsupportedInputRefusal(psbt: Psbt): String? =
        if (psbt.inputs.all(PsbtSizeCalculator::isNativeSegwit)) null else UNSUPPORTED_INPUT_REFUSAL

    const val UNSUPPORTED_INPUT_REFUSAL =
        "This transaction spends an input that isn't native segwit (P2WPKH), or doesn't say what it " +
            "spends. Permafrost can size and check only native segwit inputs, so it doesn't sign this " +
            "transaction."

    /**
     * Extracts details from a PSBT for display purposes.
     */
    fun getPsbtDetails(psbtBase64: String, isTestnet: Boolean = false): PsbtDetails? {
        AppLog.d(TAG) { "getPsbtDetails called, base64 length: ${psbtBase64.length}" }
        val psbt = try { PsbtUtils.parsePsbt(psbtBase64) } catch (_: Exception) { null } ?: return null
        return getPsbtDetails(psbt, isTestnet)
    }

    /** [getPsbtDetails] once decoded: what runs after `android.util.Base64`, which JVM tests lack. */
    internal fun getPsbtDetails(psbt: Psbt, isTestnet: Boolean = false): PsbtDetails? {
        return try {
            val chainHash = BitcoinUtils.getChainHash(isTestnet)
            val tx = psbt.global.tx

            val inputs = tx.txIn.mapIndexed { index, txIn ->
                val input = psbt.inputs.getOrNull(index)
                PsbtInput(
                    // The spent script's address, written as for an output (see PsbtUtils.describeScript)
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

            // Summed as the signer sums them, null past 21 million BTC: `sumOf` would wrap, and enough
            // outputs of up to 21 million BTC each could add up to an ordinary-looking total and fee
            val totalInput = TransactionValidity.moneyTotal(inputs.map { it.value })
            val totalOutput = TransactionValidity.moneyTotal(outputs.map { it.value })
            // What the declared amounts give; null when an input declares none, which would count as 0.
            // Unverified when a signature could be spent with a different fee (several inputs, one
            // without its previous transaction): the screen shows it marked as such.
            // Inputs that all declare 0 (a BIP-322 message PSBT) give a fee of 0, not an unknown one.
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
                virtualSize = PsbtSizeCalculator.calculateVirtualSize(psbt, tx)
            )
        } catch (_: Exception) {
            null
        }
    }
}
