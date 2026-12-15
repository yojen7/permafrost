/*
 * Copyright 2014 ACINQ SAS
 * Copyright 2026 gorunjinian
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Carried from vaultovich 0.3.1 (commit bd8101a62a47ffdd480355fa4b8dd8e0163ea8f1): the signing
 * policy of src/main/kotlin/com/gorunjinian/vaultovich/Psbt.kt (`sign`, `scriptReferencesKey`) and
 * PsbtTypes.kt (`SignPolicy`), which vaultovich, a fork of ACINQ's bitcoin-kmp, applied inside
 * `Psbt.sign`. vaultovich's files carry no header of their own; this one restates its LICENSE
 * (Apache-2.0) and NOTICE. Changed for Permafrost: a check made before bitcoin-kmp's `Psbt.sign`,
 * which takes no policy; partially signed native segwit (P2WPKH) inputs signed with SIGHASH_ALL
 * only, every other input refused; its refusals in the app's own terms.
 */
package io.github.yojen7.permafrost.domain.bitcoin.carried

import io.github.yojen7.permafrost.data.model.InputSigningRefusal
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
     * Why [key] must not sign input [inputIndex] of [psbt], or null when bitcoin-kmp may sign it:
     * a partially signed P2WPKH input paying [key], asking for SIGHASH_ALL (or nothing, which means
     * it), with a previous transaction that matches it. Without one the other inputs' amounts, and
     * so the fee, cannot be verified (the BIP-143 fee attack), so it is required unless
     * [trustWitnessUtxo].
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
