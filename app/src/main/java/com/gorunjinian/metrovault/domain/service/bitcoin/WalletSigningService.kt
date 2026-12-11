package com.gorunjinian.metrovault.domain.service.bitcoin

import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.WalletState
import com.gorunjinian.metrovault.domain.service.psbt.SingleSigSigningScope
import com.gorunjinian.vaultovich.KeyPath
import com.gorunjinian.vaultovich.utils.Either

/**
 * Orchestrates PSBT signing for the open wallet, with its loaded keys.
 *
 * Extracted from Wallet.kt to follow single responsibility principle.
 */
class WalletSigningService(
    private val bitcoinService: BitcoinService
) {
    companion object {
        /**
         * What [signSingleSig] lets the signer sign for the wallet at [derivationPath]: the keys of
         * its own account, in its own address type.
         */
        internal fun singleSigScope(derivationPath: String): SingleSigSigningScope =
            SingleSigSigningScope(KeyPath(derivationPath), DerivationPaths.getScriptType(derivationPath))
    }

    /**
     * Result of PSBT signing operation.
     */
    sealed class SigningResult {
        /**
         * Signing succeeded.
         * @property signedPsbt The signed PSBT in base64 format
         * @property alternativePathsUsed List of alternative derivation paths used (for diagnostics)
         * @property usedAddressLookupFallback true if any input was signed via Stage 3
         *   (address-lookup fallback) rather than via BIP-174 derivation path matching.
         *   UI should surface a non-blocking warning when this is true.
         * @property addressLookupInputIndices The input indices that fell through to
         *   Stage 3. Empty when `usedAddressLookupFallback` is false.
         */
        data class Success(
            val signedPsbt: String,
            val alternativePathsUsed: List<String> = emptyList(),
            val usedAddressLookupFallback: Boolean = false,
            val addressLookupInputIndices: List<Int> = emptyList(),
            /**
             * Inputs that belong to this wallet but which MetroVault declined to sign. Non-empty
             * means the PSBT came back only *partially* signed — the UI must say so, because a
             * partial result is otherwise indistinguishable from a complete one.
             */
            val refusals: List<InputSigningRefusal> = emptyList(),
        ) : SigningResult()

        /**
         * Signing failed with a specific error.
         * @property error The error type
         * @property message Human-readable error message
         */
        data class Failure(
            val error: SigningError,
            val message: String,
            /** Per-input refusals, when inputs matched this wallet but signing was declined. */
            val refusals: List<InputSigningRefusal> = emptyList(),
        ) : SigningResult()
    }

    /**
     * Specific error types for signing failures.
     */
    enum class SigningError {
        /** No wallet is currently active/loaded */
        NO_ACTIVE_WALLET,
        /** Wallet state is not loaded (keys not in memory) */
        WALLET_NOT_LOADED,
        /** PSBT signing operation failed (no inputs could be signed) */
        SIGNING_FAILED,
        /** Key derivation failed */
        KEY_DERIVATION_FAILED,
        /** The PSBT carries silent-payment fields, which Permafrost never signs (`SilentPaymentFieldGate`) */
        SILENT_PAYMENT_REJECTED,
        /** The PSBT is shaped like a BIP-322 message-signing request; Permafrost signs no messages */
        MESSAGE_SIGNING_REQUEST
    }

    /**
     * Signs a PSBT for a single-sig wallet: only inputs this wallet owns, with keys on its own
     * receive and change branches, in its own address type ([SingleSigSigningScope]). An input
     * that needs another key of the seed is refused with the key's path.
     */
    fun signSingleSig(
        psbtString: String,
        walletState: WalletState,
        isTestnet: Boolean,
    ): SigningResult {
        val masterPrivateKey = walletState.getMasterPrivateKey()
        val accountPrivateKey = walletState.getAccountPrivateKey()

        if (masterPrivateKey == null || accountPrivateKey == null) {
            return SigningResult.Failure(
                SigningError.KEY_DERIVATION_FAILED,
                "Failed to access wallet keys. Try reloading the wallet."
            )
        }

        val scriptType = DerivationPaths.getScriptType(walletState.derivationPath)
        val accountPath = KeyPath(walletState.derivationPath)

        val signingResult = bitcoinService.signPsbt(
            psbtString,
            masterPrivateKey,
            accountPrivateKey,
            scriptType,
            isTestnet,
            accountPath,
            scope = singleSigScope(walletState.derivationPath),
        )

        return when (signingResult) {
            is Either.Right -> SigningResult.Success(
                signedPsbt = signingResult.value.signedPsbt,
                alternativePathsUsed = signingResult.value.alternativePathsUsed,
                usedAddressLookupFallback = signingResult.value.usedAddressLookupFallback,
                addressLookupInputIndices = signingResult.value.addressLookupInputIndices,
                refusals = signingResult.value.refusals,
            )
            is Either.Left -> {
                val refusals = signingResult.value
                SigningResult.Failure(
                    SigningError.SIGNING_FAILED,
                    describeSigningFailure(refusals),
                    refusals = refusals,
                )
            }
        }
    }

    /**
     * Build the user-facing message for a failed signing attempt.
     *
     * A refusal is only ever recorded for an input we matched to this wallet, so its presence flips
     * the meaning of the failure entirely: not "this isn't your transaction" but "this is yours and
     * MetroVault would not sign it". The refusal text says which inputs and why, and carries that
     * meaning on its own; a preamble restating it only pushed the reason further down the card.
     */
    private fun describeSigningFailure(refusals: List<InputSigningRefusal>): String = when {
        refusals.isEmpty() ->
            "Failed to sign PSBT. The transaction may not contain inputs for this wallet."
        else -> InputSigningRefusal.describe(refusals)
    }
}
