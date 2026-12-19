// Copyright 2014 ACINQ SAS
// Copyright 2026 gorunjinian
// SPDX-License-Identifier: Apache-2.0
// Carried from vaultovich 0.3.1 (bd8101a62a47ffdd480355fa4b8dd8e0163ea8f1): the signing policy of
// Psbt.kt (`sign`, `scriptReferencesKey`) and PsbtTypes.kt (`SignPolicy`); see NOTICE.
// Changed for Permafrost: checked before bitcoin-kmp's `Psbt.sign`, which takes no policy; partially
// signed P2WPKH inputs with SIGHASH_ALL only, every other input refused; refusals in the app's terms.

package io.github.yojen7.permafrost.domain.bitcoin.carried

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.byteVector
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.Psbt

/**
 * What the signer is willing to sign. bitcoin-kmp's `Psbt.sign` signs with whatever sighash type
 * an input asks for, signs a segwit input without its previous transaction, and does not check
 * that the key is the one the input's script pays; [refusal] refuses all three before it is called.
 */
object SignPolicy {

    /**
     * Null only for a partially signed P2WPKH input paying [key], with SIGHASH_ALL (or none, which
     * means it) and a matching previous transaction. That is required unless [trustWitnessUtxo]:
     * without it the other inputs' amounts, and so the fee, can't be verified (BIP-143 fee attack).
     */
    fun refusal(psbt: Psbt, key: PrivateKey, inputIndex: Int, trustWitnessUtxo: Boolean): InputSigningRefusal? {
        val input = psbt.inputs[inputIndex] as? Input.WitnessInput.PartiallySignedWitnessInput
            ?: return InputSigningRefusal.Other(inputIndex, NOT_THIS_KEYS_P2WPKH)
        val outPoint = psbt.global.tx.txIn[inputIndex].outPoint
        val previous = input.nonWitnessUtxo
        if (previous == null) {
            if (!trustWitnessUtxo) return InputSigningRefusal.MissingPreviousTransaction(inputIndex)
        } else if (previous.txid != outPoint.txid || previous.txOut.getOrNull(outPoint.index.toInt()) != input.txOut) {
            // BIP-174: the witness UTXO must be the output of the previous transaction the input
            // spends. The reader checks this, but an Input can also be built in memory.
            return InputSigningRefusal.Other(inputIndex, PREVIOUS_TRANSACTION_MISMATCH)
        }
        if (input.txOut.publicKeyScript != Script.write(Script.pay2wpkh(key.publicKey())).byteVector()) {
            return InputSigningRefusal.Other(inputIndex, NOT_THIS_KEYS_P2WPKH)
        }
        val sighashType = input.sighashType ?: SigHash.SIGHASH_ALL
        if (sighashType != SigHash.SIGHASH_ALL) return InputSigningRefusal.SighashNotAllowed(inputIndex, sighashType)
        return null
    }

    const val NOT_THIS_KEYS_P2WPKH = "the input doesn't spend a native segwit output of the key it names"
    const val PREVIOUS_TRANSACTION_MISMATCH = "the previous transaction doesn't hold the output this input spends"
}
