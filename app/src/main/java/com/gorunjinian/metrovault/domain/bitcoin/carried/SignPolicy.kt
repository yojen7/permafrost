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
 * policy of src/main/kotlin/com/gorunjinian/vaultovich/Psbt.kt (`sign`, `checkSighashType`,
 * `scriptReferencesKey`), PsbtTypes.kt (`SignPolicy` and the failures it gives) and SigHash.kt
 * (`isValidEcdsa`). vaultovich, a fork of ACINQ's bitcoin-kmp, applied it inside `Psbt.sign`; its
 * files carry no header of their own, and this one restates its LICENSE (Apache-2.0) and NOTICE.
 * Changed for Permafrost: a check made before bitcoin-kmp's `Psbt.sign`, which takes no policy, for
 * partially signed native segwit (P2WPKH) inputs only; every other input is refused, so the Taproot,
 * silent-payment, P2WSH, nested and legacy branches are left out.
 */
package com.gorunjinian.metrovault.domain.bitcoin.carried

import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.OP_PUSHDATA
import fr.acinq.bitcoin.PrivateKey
import fr.acinq.bitcoin.PublicKey
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.ScriptElt
import fr.acinq.bitcoin.SigHash
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.Psbt

/**
 * What the signer is willing to sign. bitcoin-kmp's `Psbt.sign` signs with whatever sighash type
 * an input asks for, signs a segwit input without its previous transaction, and does not check
 * that the key appears in the script; [refusal] refuses all three before it is called.
 *
 * @param trustWitnessUtxo sign a segwit v0 input that carries no previous transaction. Without it
 *   the other inputs' amounts, and so the fee, cannot be verified (the BIP-143 fee attack).
 * @param allowedSighashTypes the sighash types an input may ask for (absent means SIGHASH_ALL).
 */
data class SignPolicy(
    val trustWitnessUtxo: Boolean = false,
    val allowedSighashTypes: Set<Int> = setOf(SigHash.SIGHASH_DEFAULT, SigHash.SIGHASH_ALL),
) {
    /**
     * Why [priv] must not sign input [inputIndex] of [psbt], or null when bitcoin-kmp may sign it.
     * A previous transaction that doesn't match its outpoint is left to bitcoin-kmp, which refuses
     * it ([fr.acinq.bitcoin.psbt.UpdateFailure.InvalidNonWitnessUtxo]).
     */
    fun refusal(psbt: Psbt, priv: PrivateKey, inputIndex: Int): SignRefusal? {
        val input = psbt.inputs.getOrNull(inputIndex) ?: return null
        if (input !is Input.WitnessInput.PartiallySignedWitnessInput) return SignRefusal.CannotSignInput(inputIndex, NOT_P2WPKH)
        val outPoint = psbt.global.tx.txIn[inputIndex].outPoint
        val nonWitnessUtxo = input.nonWitnessUtxo
        // BIP-174: "the Signer must verify that the witness UTXO matches the output referenced by
        // the non-witness UTXO". The reader checks this, but an Input can also be built in memory.
        if (nonWitnessUtxo != null && nonWitnessUtxo.txid == outPoint.txid && outPoint.index < nonWitnessUtxo.txOut.size &&
            nonWitnessUtxo.txOut[outPoint.index.toInt()] != input.txOut
        ) {
            return SignRefusal.InvalidNonWitnessUtxo("non-witness utxo output does not match witness utxo")
        }
        if (nonWitnessUtxo == null && !trustWitnessUtxo) return SignRefusal.MissingNonWitnessUtxo(inputIndex)
        val program = runCatching { Script.parse(input.txOut.publicKeyScript) }.getOrNull()
        if (program == null || !Script.isPay2wpkh(program)) return SignRefusal.CannotSignInput(inputIndex, NOT_P2WPKH)
        checkSighashType(psbt, inputIndex, input.sighashType ?: SigHash.SIGHASH_ALL)?.let { return it }
        if (!scriptReferencesKey(program, priv.publicKey())) return SignRefusal.KeyDoesNotMatchInput(inputIndex)
        return null
    }

    /**
     * The sighash type must be defined for ECDSA ([isValidEcdsa]), allowed by this policy, and not
     * SIGHASH_SINGLE without an output of the same index.
     */
    private fun checkSighashType(psbt: Psbt, inputIndex: Int, sighashType: Int): SignRefusal? = when {
        !SigHash.isValidEcdsa(sighashType) -> SignRefusal.UnsupportedSighashType(inputIndex, sighashType)
        sighashType !in allowedSighashTypes -> SignRefusal.SighashTypeNotAllowed(inputIndex, sighashType)
        SigHash.isHashSingle(sighashType) && inputIndex >= psbt.global.tx.txOut.size -> SignRefusal.SighashSingleWithoutMatchingOutput(inputIndex)
        else -> null
    }

    /**
     * Whether [script] can be satisfied by [pub]: it pushes the key itself or its HASH160 (here the
     * P2WPKH program). Only a necessary condition, but it costs nothing and stops a host from
     * collecting signatures for keys the input cannot use.
     */
    private fun scriptReferencesKey(script: List<ScriptElt>, pub: PublicKey): Boolean {
        val hash = ByteVector(pub.hash160())
        return script.any { it is OP_PUSHDATA && (it.data == pub.value || it.data == hash) }
    }

    private companion object {
        const val NOT_P2WPKH = "Permafrost signs native segwit (P2WPKH) inputs only"
    }
}

/** Why [SignPolicy] refuses an input: vaultovich's `UpdateFailure` cases that bitcoin-kmp's lacks. */
sealed class SignRefusal {
    data class InvalidNonWitnessUtxo(val reason: String) : SignRefusal()

    /** An input Permafrost does not sign: anything but a partially signed native segwit (P2WPKH) one. */
    data class CannotSignInput(val index: Int, val reason: String) : SignRefusal()

    /** An input declared a sighash type that is not defined for its script type (BIP-143). */
    data class UnsupportedSighashType(val index: Int, val sighashType: Int) : SignRefusal()

    /** The effective sighash type is well-defined but not in [SignPolicy.allowedSighashTypes]. */
    data class SighashTypeNotAllowed(val index: Int, val sighashType: Int) : SignRefusal()

    /**
     * `SIGHASH_SINGLE` was requested for an input whose index has no matching output. For legacy
     * inputs Bitcoin Core's `SignatureHash` returns the constant `1` in that case (the "SIGHASH_SINGLE
     * bug"), so the resulting signature commits to nothing about the transaction and can be replayed
     * against any other legacy UTXO of the same key. We refuse for every script type.
     */
    data class SighashSingleWithoutMatchingOutput(val index: Int) : SignRefusal()

    /**
     * A non-taproot segwit input carries `PSBT_IN_WITNESS_UTXO` only. BIP-143 signatures commit only
     * to the amount of the input being signed, so without `PSBT_IN_NON_WITNESS_UTXO` the amounts of
     * the *other* inputs (and therefore the fee shown to the user) cannot be verified. See
     * [SignPolicy.trustWitnessUtxo].
     */
    data class MissingNonWitnessUtxo(val index: Int) : SignRefusal()

    /**
     * The script being signed (scriptPubKey, redeem script or witness script) references neither the
     * signing key nor its HASH160. The signature would be useless, and a host asking for it is either
     * buggy or harvesting signatures from keys unrelated to the input.
     */
    data class KeyDoesNotMatchInput(val index: Int) : SignRefusal()
}

/**
 * The sighash types a legacy or segwit-v0 (ECDSA) signature may commit to — Bitcoin Core's
 * `IsDefinedHashtypeSignature`: strip `SIGHASH_ANYONECANPAY`, and what remains must be in
 * `SIGHASH_ALL..SIGHASH_SINGLE`.
 *
 * Note `SIGHASH_DEFAULT` (0x00) is **not** valid here — it is taproot-only.
 *
 * Two distinct things go wrong without this guard, because the digest commits to the full
 * 32-bit value (`writeUInt32`) while only the low byte is appended to the signature:
 *  - an undefined byte (0x00, 0x41, …) yields a signature no verifier will accept;
 *  - a value above one byte (0x101) signs over 0x00000101 while the verifier recomputes with
 *    0x00000001, so the signature is silently unverifiable.
 */
@Suppress("UnusedReceiverParameter")
fun SigHash.isValidEcdsa(sighashType: Int): Boolean =
    sighashType in SigHash.SIGHASH_ALL..SigHash.SIGHASH_SINGLE ||
        sighashType in (SigHash.SIGHASH_ANYONECANPAY or SigHash.SIGHASH_ALL)..(SigHash.SIGHASH_ANYONECANPAY or SigHash.SIGHASH_SINGLE)
