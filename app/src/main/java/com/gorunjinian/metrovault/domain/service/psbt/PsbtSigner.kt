package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.metrovault.core.logging.AppLog
import com.gorunjinian.vaultovich.*
import com.gorunjinian.vaultovich.utils.Either
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.SigningResult
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils

/**
 * Handles PSBT signing operations.
 */
internal object PsbtSigner {
    private const val TAG = "PsbtSigner"

    /**
     * Signs the inputs of a PSBT that name this seed's keys in their BIP-174 derivation entries
     * ([PsbtKeyResolver]), within [scope].
     *
     * @param psbtBase64 Base64 encoded PSBT
     * @param masterPrivateKey Master private key, from which each declared path is derived
     * @param isTestnet Whether this is a testnet wallet
     * @param scope See [signParsedPsbt]
     * @return the signed PSBT, or the per-input refusals that prevented signing (empty when the
     *   PSBT could not be parsed or signing failed, and when nothing in it was ours)
     */
    fun signPsbt(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): Either<List<InputSigningRefusal>, SigningResult> {
        return try {
            val psbtBytes = android.util.Base64.decode(psbtBase64, android.util.Base64.NO_WRAP)

            // Try parsing, with fallback to stripped xpubs
            val psbt = when (val psbtResult = Psbt.read(psbtBytes)) {
                is Either.Right -> psbtResult.value
                is Either.Left -> {
                    // Retry with stripped global xpubs
                    val strippedBytes = PsbtUtils.stripGlobalXpubs(psbtBytes)
                        ?: return Either.Left(emptyList())
                    when (val retryResult = Psbt.read(strippedBytes)) {
                        is Either.Right -> retryResult.value
                        is Either.Left -> return Either.Left(emptyList())
                    }
                }
            }

            signParsedPsbt(psbt, masterPrivateKey, isTestnet, scope).map { signed ->
                val signedBytes = Psbt.write(signed.psbt).toByteArray()
                SigningResult(
                    signedPsbt = android.util.Base64.encodeToString(signedBytes, android.util.Base64.NO_WRAP),
                    // Carried on the success path too: a partially-signed PSBT otherwise looks
                    // like a clean success while silently omitting an input.
                    refusals = signed.refusals,
                )
            }
        } catch (e: Exception) {
            // Keep internal exception text out of the UI; the detail is in the debug log.
            AppLog.e(TAG, e) { "Exception during PSBT signing: ${e.message}" }
            Either.Left(emptyList())
        }
    }

    /** What [signParsedPsbt] produces: the signed psbt and the inputs of ours it refused. */
    internal data class ParsedSigningResult(
        val psbt: Psbt,
        val refusals: List<InputSigningRefusal>,
    )

    /**
     * The per-input signing loop over an already-parsed PSBT. Kept separate from [signPsbt] so
     * it can be exercised directly: `android.util.Base64` is stubbed out under unit tests.
     *
     * @param scope Which inputs this session may sign, and with which keys: the open wallet's
     *   (`WalletSigningService.signSingleSig`). Every key resolved for an input is checked against
     *   it before that input is signed; an input it declines is refused with its reason, and the
     *   others are still signed.
     * @return the signed psbt and diagnostics, or the refusals recorded for inputs that matched
     *   this wallet — when no input was signed, or when a previous transaction is missing, in
     *   which case any signatures already produced are withheld as well.
     */
    internal fun signParsedPsbt(
        psbt: Psbt,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): Either<List<InputSigningRefusal>, ParsedSigningResult> {
        // Compute wallet fingerprint for BIP-174 matching
        val walletFingerprint = BitcoinUtils.computeFingerprintLong(masterPrivateKey.publicKey)

        // vaultovich's default policy refuses a segwit v0 input that lacks PSBT_IN_NON_WITNESS_UTXO:
        // without the previous transaction the *other* inputs' amounts, and so the fee, cannot be
        // verified (the BIP-143 fee attack, CVE-2020-14199). That attack needs two or more inputs
        // and two signing rounds; with a single input the one signature commits to the only amount
        // there is. Sparrow omits previous transactions for segwit wallets over QR, so demanding
        // them for single-input spends would refuse every ordinary transaction for no gain. A
        // multi-input spend must carry them; Permafrost has no override.
        val policy = SignPolicy(trustWitnessUtxo = psbt.inputs.size == 1)

        var signedPsbt = psbt
        var signedCount = 0
        // Inputs we matched to this wallet but then declined to sign. Recorded only when key
        // resolution succeeded, so a non-empty list means "yours, but refused" — never "not yours".
        val refusals = mutableListOf<InputSigningRefusal>()
        val signedInputs = mutableListOf<Int>()  // For the whole-transaction amount check below

        AppLog.d(TAG) { "Signing PSBT with ${psbt.inputs.size} inputs" }

        psbt.inputs.forEachIndexed { index, input ->
            // An already-finalized input carries its final scriptSig/witness and needs nothing from
            // us; `Psbt.sign` would decline it as "already finalized", which the UI would then
            // report as a partial signature on a transaction that is in fact complete.
            if (input.isFinalized) {
                AppLog.d(TAG) { "Input $index already finalized, skipping" }
                return@forEachIndexed
            }
            AppLog.d(TAG) { "Processing input $index, derivationPaths: ${input.derivationPaths.size}" }
            when (val attempt = trySignWithDerivationPath(
                signedPsbt, index, input, masterPrivateKey, walletFingerprint, isTestnet, policy, scope
            )) {
                is SignAttempt.Signed -> {
                    signedPsbt = attempt.psbt
                    signedCount++
                    signedInputs += index
                    AppLog.d(TAG) { "Input $index signed via BIP-174" }
                }
                is SignAttempt.Refused -> {
                    AppLog.w(TAG) { "Input $index refused: ${attempt.refusal}" }
                    refusals.add(attempt.refusal)
                }
                SignAttempt.NotOurs -> AppLog.d(TAG) { "Input $index: names no key of this seed" }
            }
        }

        AppLog.d(TAG) { "Signed $signedCount of ${psbt.inputs.size} inputs" }
        // The policy above checks only the inputs we sign. An input of ours that the PSBT passes off
        // as someone else's is skipped as not ours while the fee shown trusts the amount it claims,
        // so a non-taproot signature in a multi-input transaction also needs every other input's
        // previous transaction (see FeeVerification). Such a refusal may name an input that is not
        // ours, but only when one of ours is signed or refused.
        refusals += FeeVerification.missingPreviousTransactions(psbt, signedInputs, refusals)
        refusals.sortBy { it.inputIndex }
        // No signature for a transaction that can never be valid (see TransactionValidity). That
        // is the reason to report, so a pending previous-transaction refusal is dropped.
        if (signedCount > 0) {
            TransactionValidity.invalidReason(psbt)?.let { reason ->
                AppLog.w(TAG) { "Withholding $signedCount signature(s): $reason" }
                val invalid = signedInputs.map { InputSigningRefusal.Other(it, reason) }
                return Either.Left(
                    (refusals.filterNot { it is InputSigningRefusal.MissingPreviousTransaction } + invalid)
                        .sortedBy { it.inputIndex }
                )
            }
        }
        // A missing previous transaction refuses the whole attempt: no signature may leave the
        // device, since a PSBT with some inputs signed is exactly the first half of the two-round
        // fee attack. It is reported as refused rather than as a partial success.
        val heldBack = refusals.any { it is InputSigningRefusal.MissingPreviousTransaction }
        if (signedCount == 0 || heldBack) {
            if (heldBack && signedCount > 0) {
                AppLog.w(TAG) { "Withholding $signedCount signature(s): previous transactions missing" }
            }
            return Either.Left(refusals)
        }

        return Either.Right(
            ParsedSigningResult(
                psbt = signedPsbt,
                refusals = refusals,
            )
        )
    }

    /** True for the three finalized [Input] subtypes: nothing further can or should be signed. */
    private val Input.isFinalized: Boolean
        get() = this is Input.FinalizedInputWithoutUtxo ||
            this is Input.WitnessInput.FinalizedWitnessInput ||
            this is Input.NonWitnessInput.FinalizedNonWitnessInput

    /**
     * Attempts to sign an input with the key its BIP-174 derivation metadata names.
     *
     * @return [SignAttempt.NotOurs] when no key could be resolved, [SignAttempt.Refused] when a key
     *         was resolved but signing was declined (by [scope], or by the library), otherwise the
     *         signed psbt.
     */
    private fun trySignWithDerivationPath(
        psbt: Psbt,
        inputIndex: Int,
        input: Input,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        walletFingerprint: Long,
        isTestnet: Boolean,
        policy: SignPolicy,
        scope: SingleSigSigningScope,
    ): SignAttempt {
        val candidates = PsbtKeyResolver.resolveFromDerivationPaths(
            input, masterPrivateKey, walletFingerprint, isTestnet
        )
        if (candidates.isEmpty()) return SignAttempt.NotOurs
        if (spendsTaproot(input)) return SignAttempt.Refused(InputSigningRefusal.TaprootInput(inputIndex))
        // The key the scope accepts, if any declared key is one: an input can name a foreign key
        // of this seed beside the wallet's own, and the script decides which one spends it. When
        // the scope accepts none, the first key's refusal is reported.
        var firstRefusal: InputSigningRefusal? = null
        val resolved = candidates.firstOrNull { candidate ->
            val refusal = scope.refusal(inputIndex, input, candidate.keyPath, candidate.publicKey)
            if (refusal != null && firstRefusal == null) firstRefusal = refusal
            refusal == null
        } ?: return SignAttempt.Refused(checkNotNull(firstRefusal))
        return when (val signed = psbt.sign(resolved.privateKey, inputIndex, policy)) {
            is Either.Right -> SignAttempt.Signed(signed.value.psbt)
            is Either.Left -> SignAttempt.Refused(InputSigningRefusal.from(inputIndex, signed.value))
        }
    }

    /**
     * Whether [input] spends a Taproot output (segwit v1 with a 32-byte program). Permafrost never
     * signs one, so no key it resolves reaches `Psbt.sign` for it, which would sign with Schnorr.
     */
    private fun spendsTaproot(input: Input): Boolean =
        PsbtUtils.getInputScriptPubKey(input)?.let { runCatching { Script.isPay2tr(it) }.getOrDefault(false) } == true

    /** Outcome of trying to sign one input. */
    private sealed class SignAttempt {
        /** No key for this input could be resolved — the input is not ours. */
        data object NotOurs : SignAttempt()

        /** A key was resolved, but signing was declined. This is what the user needs told. */
        data class Refused(val refusal: InputSigningRefusal) : SignAttempt()

        data class Signed(val psbt: Psbt) : SignAttempt()
    }
}
