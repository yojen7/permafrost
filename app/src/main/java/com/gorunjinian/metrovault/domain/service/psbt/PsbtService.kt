package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.metrovault.data.model.PsbtDetails
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.SigningResult
import com.gorunjinian.vaultovich.DeterministicWallet
import com.gorunjinian.vaultovich.utils.Either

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
     * Signs the inputs of a PSBT that name this seed's keys in their BIP-174 derivation entries,
     * within [scope]; see [PsbtSigner.signPsbt].
     *
     * @return the signed PSBT, or the per-input refusals that prevented signing
     */
    fun signPsbt(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): Either<List<InputSigningRefusal>, SigningResult> =
        PsbtSigner.signPsbt(psbtBase64, masterPrivateKey, isTestnet, scope)

    /**
     * Extracts details from a PSBT for display purposes.
     */
    fun getPsbtDetails(psbtBase64: String, isTestnet: Boolean = false): PsbtDetails? =
        PsbtAnalyzer.getPsbtDetails(psbtBase64, isTestnet)
}
