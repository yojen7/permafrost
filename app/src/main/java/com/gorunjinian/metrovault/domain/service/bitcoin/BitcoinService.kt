package com.gorunjinian.metrovault.domain.service.bitcoin

import fr.acinq.bitcoin.*
import com.gorunjinian.metrovault.data.model.BitcoinAddress
import com.gorunjinian.metrovault.data.model.DerivedWalletKeys
import com.gorunjinian.metrovault.data.model.PsbtDetails
import com.gorunjinian.metrovault.domain.bitcoin.carried.ScriptType
import com.gorunjinian.metrovault.data.model.SigningRefusal
import com.gorunjinian.metrovault.data.model.SigningResult
import com.gorunjinian.metrovault.domain.service.psbt.PsbtService
import com.gorunjinian.metrovault.domain.service.psbt.SingleSigSigningScope
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils
import com.gorunjinian.metrovault.core.util.hexToByteArray
import fr.acinq.bitcoin.utils.Either

/**
 * Facade service for all Bitcoin-related operations.
 * Delegates to focused services for specific functionality:
 * - MnemonicService: BIP39 mnemonic operations
 * - AddressService: Address generation and verification
 * - KeyEncodingService: Extended key encoding and descriptors
 * - PsbtService: PSBT parsing and signing
 *
 * This class maintains backward compatibility with existing callers.
 */
@Suppress("unused")
class BitcoinService {

    // Delegate services
    private val mnemonicService = MnemonicService()
    private val addressService = AddressService()
    private val psbtService = PsbtService()

    // ==================== Mnemonic Operations (delegated to MnemonicService) ====================

    @Suppress("unused") // Public API for future use/testing
    /** For the duress throwaway wallet only; see [MnemonicService.generateMnemonic]. */
    fun generateMnemonic(wordCount: Int): List<String> =
        mnemonicService.generateMnemonic(wordCount)

    fun validateMnemonic(words: List<String>): Boolean =
        mnemonicService.validateMnemonic(words)

    fun calculateFingerprint(mnemonicWords: List<String>, passphrase: String): String? =
        mnemonicService.calculateFingerprint(mnemonicWords, passphrase)

    /**
     * Calculates master fingerprint from a hex-encoded BIP39 seed.
     * Used for calculating fingerprints from session seeds (after passphrase derivation).
     *
     * @param seedHex Hex-encoded 64-byte BIP39 seed
     * @return 8-character hex fingerprint or null on error
     */
    fun calculateFingerprintFromSeed(seedHex: String): String? {
        val seedBytes = try {
            seedHex.hexToByteArray()
        } catch (e: Exception) {
            return null
        }
        return try {
            fingerprint(seedBytes)
        } finally {
            seedBytes.fill(0)
        }
    }

    /** The master fingerprint of the BIP-39 [seed], which is only read; null on error. */
    fun fingerprint(seed: ByteArray): String? = try {
        val master = MasterKey.of(seed)
        try {
            BitcoinUtils.computeFingerprintHex(master.key.publicKey)
        } finally {
            master.wipe()
        }
    } catch (e: Exception) {
        null
    }

    // ==================== Wallet Creation ====================

    fun createWalletFromMnemonic(
        mnemonicWords: List<String>,
        passphrase: String = "",
        derivationPath: String
    ): DerivedWalletKeys? {
        val seed = try {
            SeedTextRules.toSeed(mnemonicWords, passphrase)
        } catch (_: Exception) {
            return null
        }
        return try {
            walletFromSeed(seed, derivationPath)
        } finally {
            seed.fill(0)
        }
    }

    fun createWalletFromSeed(
        seedHex: String,
        derivationPath: String
    ): DerivedWalletKeys? {
        val seedBytes = try {
            seedHex.hexToByteArray()
        } catch (e: Exception) {
            return null
        }
        return try {
            walletFromSeed(seedBytes, derivationPath)
        } finally {
            seedBytes.fill(0)
        }
    }

    /**
     * The wallet of the BIP-39 [seed], which is only read: its master key ([MasterKey], which the
     * caller wipes), the account key at [derivationPath] and the master fingerprint. Null on error,
     * with nothing kept.
     */
    fun walletFromSeed(seed: ByteArray, derivationPath: String): DerivedWalletKeys? {
        val master = try {
            MasterKey.of(seed)
        } catch (e: Exception) {
            return null
        }
        return try {
            val path = BitcoinUtils.parseDerivationPath(derivationPath)
            val accountPublicKey = master.key.derivePrivateKey(path).extendedPublicKey
            val fingerprint = BitcoinUtils.computeFingerprintHex(master.key.publicKey)
            DerivedWalletKeys(master = master, accountPublicKey = accountPublicKey, fingerprint = fingerprint)
        } catch (e: Exception) {
            master.wipe()
            null
        }
    }

    // ==================== Address Operations (delegated to AddressService) ====================

    fun generateAddress(
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        index: Int,
        isChange: Boolean,
        scriptType: ScriptType,
        isTestnet: Boolean = false
    ): BitcoinAddress? = addressService.generateAddress(accountPublicKey, index, isChange, scriptType, isTestnet)

    // ==================== PSBT Operations (delegated to PsbtService) ====================

    fun signPsbt(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): Either<SigningRefusal, SigningResult> =
        psbtService.signPsbt(psbtBase64, masterPrivateKey, isTestnet, scope)

    fun signingRefusal(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): SigningRefusal? = psbtService.signingRefusal(psbtBase64, masterPrivateKey, isTestnet, scope)

    fun getPsbtDetails(psbtBase64: String, isTestnet: Boolean = false): PsbtDetails? =
        psbtService.getPsbtDetails(psbtBase64, isTestnet)
}
