package io.github.yojen7.permafrost.domain.service.psbt

import io.github.yojen7.permafrost.data.model.PsbtDetails
import io.github.yojen7.permafrost.data.model.SigningRefusal
import io.github.yojen7.permafrost.data.model.SigningResult
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.utils.Either

/**
 * Service responsible for PSBT (Partially Signed Bitcoin Transaction) operations.
 * 
 * This is the public facade for all PSBT functionality. It delegates to specialized
 * internal modules for each concern:
 * - [PsbtSigner] - Signing operations
 * - [PsbtAnalyzer] - Analysis and details extraction
 * - [PsbtSizeCalculator] - Transaction size calculations
 * - [PsbtUtils] - Shared utilities
 */
@Suppress("KDocUnresolvedReference")
class PsbtService {

    /**
     * Signs every input of a PSBT, each a coin of the wallet [scope] describes, or none; see
     * [PsbtSigner.signPsbt].
     *
     * @return the signed PSBT, or why nothing was signed
     */
    fun signPsbt(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
        releaseRefusal: () -> SigningRefusal? = { null },
    ): Either<SigningRefusal, SigningResult> =
        PsbtSigner.signPsbt(psbtBase64, masterPrivateKey, isTestnet, scope, releaseRefusal)

    /** Why [signPsbt] won't sign this PSBT, or null when it signs every input; see [PsbtSigner.signingRefusal]. */
    fun signingRefusal(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): SigningRefusal? = PsbtSigner.signingRefusal(psbtBase64, masterPrivateKey, isTestnet, scope)

    /**
     * Extracts details from a PSBT for display purposes.
     */
    fun getPsbtDetails(psbtBase64: String, isTestnet: Boolean = false): PsbtDetails? =
        PsbtAnalyzer.getPsbtDetails(psbtBase64, isTestnet)
}
