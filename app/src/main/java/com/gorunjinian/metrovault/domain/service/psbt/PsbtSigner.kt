package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.metrovault.domain.bitcoin.carried.SignPolicy
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.psbt.Psbt
import fr.acinq.bitcoin.utils.Either
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.SigningRefusal
import com.gorunjinian.metrovault.data.model.SigningResult

/**
 * Signs a PSBT for the open wallet: every input, or none ([SigningGate]).
 */
internal object PsbtSigner {

    /** What a PSBT that couldn't be read, or a signing attempt that failed, is refused with. */
    const val UNREADABLE = "Couldn't read this PSBT, so nothing was signed."

    /**
     * Signs every input of a PSBT with the key [SigningGate] finds for it, within [scope].
     *
     * @param psbtBase64 Base64 encoded PSBT
     * @param masterPrivateKey Master private key, from which each declared path is derived
     * @param isTestnet Whether this is a testnet wallet
     * @param scope See [signParsedPsbt]
     * @return the signed PSBT, or why nothing was signed
     */
    fun signPsbt(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): Either<SigningRefusal, SigningResult> {
        return try {
            val psbt = PsbtUtils.parsePsbt(psbtBase64) ?: return Either.Left(SigningRefusal(UNREADABLE))
            signParsedPsbt(psbt, masterPrivateKey, isTestnet, scope).map { signed ->
                val signedBytes = Psbt.write(signed).toByteArray()
                SigningResult(android.util.Base64.encodeToString(signedBytes, android.util.Base64.NO_WRAP))
            }
        } catch (e: Exception) {
            // Keep internal exception text out of the UI
            Either.Left(SigningRefusal(UNREADABLE))
        }
    }

    /**
     * Why [signPsbt] won't sign [psbtBase64], or null when it signs every input: [SigningGate]'s
     * refusal, for the review to show before Sign is offered.
     */
    fun signingRefusal(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): SigningRefusal? = try {
        val psbt = PsbtUtils.parsePsbt(psbtBase64)
        if (psbt == null) SigningRefusal(UNREADABLE) else SigningGate.check(psbt, masterPrivateKey, isTestnet, scope).left
    } catch (e: Exception) {
        SigningRefusal(UNREADABLE)
    }

    /**
     * Signs every input of an already-parsed PSBT. Kept separate from [signPsbt] so it can be
     * exercised directly: `android.util.Base64` is stubbed out under unit tests.
     *
     * @param scope Which inputs this session may sign, and with which keys: the open wallet's
     *   (`WalletSigningService.signSingleSig`)
     * @return the psbt with every input signed, or why nothing was signed: [SigningGate]'s
     *   refusal, or the signing policy's or bitcoin-kmp's for an input they then declined. No
     *   signature leaves the device unless every input has one.
     */
    internal fun signParsedPsbt(
        psbt: Psbt,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): Either<SigningRefusal, Psbt> {
        val keys = when (val gate = SigningGate.check(psbt, masterPrivateKey, isTestnet, scope)) {
            is Either.Left -> return Either.Left(gate.value)
            is Either.Right -> gate.value
        }
        // bitcoin-kmp's Psbt.sign takes no policy, so the one vaultovich applied inside it is checked
        // first (SignPolicy): a native segwit input, a sighash type of SIGHASH_ALL, a key its
        // script names, and its previous transaction. That default refuses a segwit v0 input that
        // lacks PSBT_IN_NON_WITNESS_UTXO: without the previous transaction the *other* inputs'
        // amounts, and so the fee, cannot be verified (the BIP-143 fee attack, CVE-2020-14199).
        // That attack needs two or more inputs and two signing rounds; with a single input the one
        // signature commits to the only amount there is. Sparrow omits previous transactions for
        // segwit wallets over QR, so demanding them for single-input spends would refuse every
        // ordinary transaction for no gain. A multi-input spend must carry them (the gate has
        // checked); Permafrost has no override.
        val policy = SignPolicy(trustWitnessUtxo = psbt.inputs.size == 1)
        var signed = psbt
        keys.forEachIndexed { index, key ->
            policy.refusal(signed, key, index)?.let {
                return Either.Left(SigningRefusal.of(listOf(InputSigningRefusal.from(index, it))))
            }
            signed = when (val result = signed.sign(key, index)) {
                is Either.Right -> result.value.psbt
                is Either.Left -> return Either.Left(SigningRefusal.of(listOf(InputSigningRefusal.from(index, result.value))))
            }
        }
        return Either.Right(signed)
    }
}
