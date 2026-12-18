package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.Network
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.utils.Either

/**
 * Orchestrates PSBT signing for the open wallet, with its loaded keys.
 *
 * Extracted from Wallet.kt to follow single responsibility principle.
 */
class WalletSigningService {
    companion object {
        /**
         * What [signSingleSig] lets the signer sign for the wallet at [derivationPath]: the keys of
         * its own account, in its own address type.
         */
        internal fun singleSigScope(derivationPath: String): SingleSigSigningScope =
            SingleSigSigningScope(KeyPath(derivationPath), DerivationPaths.getScriptType(derivationPath))

        internal fun releaseRefusal(key: WalletKey): SigningRefusal? =
            if (key.isOpen) null else SigningRefusal(KEYS_UNAVAILABLE)

        private const val KEYS_UNAVAILABLE = "Failed to access wallet keys. Try reloading the wallet."
    }

    /**
     * Result of PSBT signing operation.
     */
    sealed class SigningResult {
        /**
         * Every input is signed.
         * @property signedPsbt The signed PSBT in base64 format
         */
        data class Success(val signedPsbt: String) : SigningResult()

        /**
         * Nothing is signed.
         * @property error The error type
         * @property message Human-readable error message
         * @property refusals The inputs that stopped signing, when the reason is theirs
         */
        data class Failure(
            val error: SigningError,
            val message: String,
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
        /** The PSBT was refused (`SigningGate`) or couldn't be read, so nothing was signed */
        SIGNING_FAILED,
        /** Key derivation failed */
        KEY_DERIVATION_FAILED,
    }

    /**
     * Why [signSingleSig] won't sign [psbtString] for the open wallet, or null when it signs every
     * input: the signing gate (`SigningGate`), asked with the keys and scope signing uses.
     */
    fun signingRefusal(psbtString: String, key: WalletKey): SigningRefusal? {
        // The key leaves the lock here, as it did; M4 derives under it instead
        val masterPrivateKey = key.withMaster { it } ?: return SigningRefusal(KEYS_UNAVAILABLE)
        return PsbtSigner.signingRefusal(
            psbtString, masterPrivateKey, key.network == Network.TESTNET, singleSigScope(key.accountPath.toString())
        )
    }

    /**
     * Signs a PSBT for the open wallet: every input, each a coin of the wallet ([SingleSigSigningScope]),
     * or none, with the reason.
     */
    fun signSingleSig(psbtString: String, key: WalletKey): SigningResult {
        val masterPrivateKey = key.withMaster { it }
            ?: return SigningResult.Failure(SigningError.KEY_DERIVATION_FAILED, KEYS_UNAVAILABLE)

        val signingResult = PsbtSigner.signPsbt(
            psbtString,
            masterPrivateKey,
            key.network == Network.TESTNET,
            scope = singleSigScope(key.accountPath.toString()),
            releaseRefusal = { releaseRefusal(key) },
        )

        return when (signingResult) {
            is Either.Right -> SigningResult.Success(signingResult.value.signedPsbt)
            is Either.Left -> SigningResult.Failure(
                SigningError.SIGNING_FAILED,
                signingResult.value.message,
                refusals = signingResult.value.inputs,
            )
        }
    }
}
