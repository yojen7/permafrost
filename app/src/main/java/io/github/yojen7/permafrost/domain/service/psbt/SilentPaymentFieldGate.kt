package io.github.yojen7.permafrost.domain.service.psbt

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.psbt.DataEntry
import io.github.yojen7.permafrost.btc.psbt.Psbt

/**
 * Permafrost has no silent payments (BIP-352): it neither pays a silent-payment address nor spends
 * a silent payment it received. A PSBT that carries any field BIP-375 or BIP-376 defines is
 * refused whole by the signing gate ([SigningGate]), which the review asks before it offers Sign
 * and the signer again before it signs.
 *
 * bitcoin-kmp keeps these fields in each map's unknown entries, keyed by their type, so this reads
 * the key type of every global, input and output entry it did not otherwise recognize.
 */
internal object SilentPaymentFieldGate {
    // BIP-375, global
    private const val PSBT_GLOBAL_SP_ECDH_SHARE = 0x07L
    private const val PSBT_GLOBAL_SP_DLEQ = 0x08L

    // BIP-375, per input
    private const val PSBT_IN_SP_ECDH_SHARE = 0x1dL
    private const val PSBT_IN_SP_DLEQ = 0x1eL

    // BIP-376, per input
    private const val PSBT_IN_SP_SPEND_BIP32_DERIVATION = 0x1fL
    private const val PSBT_IN_SP_TWEAK = 0x20L

    // BIP-375, per output
    private const val PSBT_OUT_SP_V0_INFO = 0x09L
    private const val PSBT_OUT_SP_V0_LABEL = 0x0aL

    internal val GLOBAL_TYPES = setOf(PSBT_GLOBAL_SP_ECDH_SHARE, PSBT_GLOBAL_SP_DLEQ)
    internal val INPUT_TYPES = setOf(
        PSBT_IN_SP_ECDH_SHARE, PSBT_IN_SP_DLEQ, PSBT_IN_SP_SPEND_BIP32_DERIVATION, PSBT_IN_SP_TWEAK
    )
    internal val OUTPUT_TYPES = setOf(PSBT_OUT_SP_V0_INFO, PSBT_OUT_SP_V0_LABEL)

    const val REFUSAL =
        "This transaction carries silent-payment data (BIP-375 or BIP-376). Permafrost doesn't " +
            "pay or spend silent payments, so it won't sign it."

    /** [REFUSAL] when [psbt] carries a silent-payment field anywhere; null when it carries none. */
    fun refusal(psbt: Psbt): String? = if (carriesSilentPaymentField(psbt)) REFUSAL else null

    fun carriesSilentPaymentField(psbt: Psbt): Boolean =
        psbt.global.unknown.any { it.hasType(GLOBAL_TYPES) } ||
            psbt.inputs.any { input -> input.unknown.any { it.hasType(INPUT_TYPES) } } ||
            psbt.outputs.any { output -> output.unknown.any { it.hasType(OUTPUT_TYPES) } }

    private fun DataEntry.hasType(types: Set<Long>): Boolean = keyType(key)?.let { it in types } ?: false

    /**
     * The key type, the compact size that starts a PSBT key (BIP-174), in any of its encodings, so
     * that a type written in more bytes than it needs is still recognized. Null for an empty key or
     * one too short for its own length prefix.
     */
    internal fun keyType(key: ByteVector): Long? {
        if (key.size() == 0) return null
        val first = key[0].toInt() and 0xff
        val width = when (first) {
            0xfd -> 2
            0xfe -> 4
            0xff -> 8
            else -> return first.toLong()
        }
        if (key.size() < 1 + width) return null
        var value = 0L
        for (i in width downTo 1) value = (value shl 8) or (key[i].toLong() and 0xff)
        return value
    }
}
