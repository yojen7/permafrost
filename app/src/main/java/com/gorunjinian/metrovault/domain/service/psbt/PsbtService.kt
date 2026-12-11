package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.metrovault.data.model.PsbtDetails
import com.gorunjinian.vaultovich.ScriptType
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.SigningResult
import com.gorunjinian.vaultovich.DeterministicWallet
import com.gorunjinian.vaultovich.KeyPath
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
     * Signs a PSBT using BIP-174 compliant approach with path-agnostic fallback:
     * 1. First tries to use derivation path metadata from the PSBT (fast, reliable)
     * 2. If fingerprint matches but pubkey doesn't, tries standard alternative paths
     * 3. Falls back to address scanning if no metadata available
     *
     * @param psbtBase64 Base64 encoded PSBT
     * @param masterPrivateKey Master private key for full path derivation (BIP-174)
     * @param accountPrivateKey Account-level private key for fallback address scanning
     * @param scriptType Script type for address generation in fallback
     * @param isTestnet Whether this is a testnet wallet
     * @param scope Which inputs this session may sign; see [PsbtSigner.signParsedPsbt]
     * @return the signed PSBT and diagnostics, or the per-input refusals that prevented signing
     */
    fun signPsbt(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        accountPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        scriptType: ScriptType,
        isTestnet: Boolean = false,
        accountPath: KeyPath,
        scope: SingleSigSigningScope? = null,
    ): Either<List<InputSigningRefusal>, SigningResult> = PsbtSigner.signPsbt(
        psbtBase64, masterPrivateKey, accountPrivateKey, scriptType, isTestnet, accountPath, scope
    )

    /**
     * Extracts details from a PSBT for display purposes.
     */
    fun getPsbtDetails(psbtBase64: String, isTestnet: Boolean = false): PsbtDetails? =
        PsbtAnalyzer.getPsbtDetails(psbtBase64, isTestnet)
}
