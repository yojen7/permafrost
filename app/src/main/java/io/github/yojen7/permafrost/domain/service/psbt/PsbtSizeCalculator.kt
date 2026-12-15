package io.github.yojen7.permafrost.domain.service.psbt

import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.btc.psbt.*

/**
 * The virtual size of the transaction a PSBT signs, for the fee rate on review. Permafrost sizes
 * native segwit (P2WPKH) inputs only: an input of any other kind isn't estimated, and the whole
 * transaction then has no size, so signing is refused ([PsbtAnalyzer.unsupportedInputRefusal]).
 */
internal object PsbtSizeCalculator {

    /** Low-R/low-S DER at most, plus the sighash byte, when none is present yet. */
    private const val ESTIMATED_ECDSA_SIG_SIZE = 71

    /** A compressed public key. */
    private const val PUBLIC_KEY_SIZE = 33

    /** Outpoint (36) + empty scriptSig length (1) + sequence (4). */
    private const val INPUT_BASE_SIZE = 41

    /**
     * The virtual size (vBytes) of the final signed transaction, or null when an input isn't a
     * native segwit one. A finalized input counts its actual witness; an unsigned one its
     * signature when present, an estimate otherwise.
     */
    fun calculateVirtualSize(psbt: Psbt, tx: Transaction): Int? {
        var weight = 0L
        for (input in psbt.inputs) {
            weight += inputWeight(input) ?: return null
        }
        for (txOut in tx.txOut) {
            val scriptLen = txOut.publicKeyScript.size()
            weight += 4L * (8 + varIntSize(scriptLen.toLong()) + scriptLen)
        }
        // version(4) + input count + output count + locktime(4), and the segwit marker and flag
        // (2 bytes at witness weight)
        val overhead = 4 + varIntSize(psbt.inputs.size.toLong()) + varIntSize(tx.txOut.size.toLong()) + 4
        weight += 4L * overhead + 2
        return ((weight + 3) / 4).toInt()
    }

    /** Whether [input] spends a native segwit (P2WPKH) output named by its witness UTXO. */
    fun isNativeSegwit(input: Input): Boolean =
        input is Input.WitnessInput &&
            runCatching { Script.isPay2wpkh(Script.parse(input.txOut.publicKeyScript)) }.getOrDefault(false)

    /** The weight of [input] in the signed transaction; null when it isn't native segwit. */
    private fun inputWeight(input: Input): Long? {
        if (!isNativeSegwit(input)) return null
        val witnessSize = when (input) {
            is Input.WitnessInput.FinalizedWitnessInput -> {
                // P2WPKH spends with an empty scriptSig; anything else isn't one
                if (input.scriptSig?.isNotEmpty() == true) return null
                ScriptWitness.write(input.scriptWitness).size
            }
            is Input.WitnessInput.PartiallySignedWitnessInput -> {
                val sigSize = input.partialSigs.values.firstOrNull()?.size() ?: ESTIMATED_ECDSA_SIG_SIZE
                // items count, then the signature and the public key, each with its length
                1 + varIntSize(sigSize.toLong()) + sigSize + 1 + PUBLIC_KEY_SIZE
            }
            else -> return null
        }
        return 4L * INPUT_BASE_SIZE + witnessSize
    }

    /** The size of a Bitcoin variable-length integer encoding. */
    private fun varIntSize(value: Long): Int = when {
        value < 0xFD -> 1
        value <= 0xFFFF -> 3
        value <= 0xFFFFFFFFL -> 5
        else -> 9
    }
}
