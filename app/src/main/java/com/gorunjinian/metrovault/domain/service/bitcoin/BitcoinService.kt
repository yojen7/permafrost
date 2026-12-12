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
import com.gorunjinian.metrovault.domain.service.util.WalletConstants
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
        return try {
            val seedBytes = seedHex.hexToByteArray()
            val masterPrivateKey = try {
                DeterministicWallet.generate(seedBytes)
            } finally {
                seedBytes.fill(0)
            }
            BitcoinUtils.computeFingerprintHex(masterPrivateKey.publicKey)
        } catch (e: Exception) {
            null
        }
    }

    // ==================== Wallet Creation ====================

    fun createWalletFromMnemonic(
        mnemonicWords: List<String>,
        passphrase: String = "",
        derivationPath: String
    ): DerivedWalletKeys? {
        return try {
            val seed = SeedTextRules.toSeed(mnemonicWords, passphrase)
            // The ByteArray overload hashes the seed in place without copying it, so zeroing
            // it afterwards leaves no seed bytes behind once the master key exists.
            val masterPrivateKey = try {
                DeterministicWallet.generate(seed)
            } finally {
                seed.fill(0)
            }
            val path = BitcoinUtils.parseDerivationPath(derivationPath)
            val accountPublicKey = masterPrivateKey.derivePrivateKey(path).extendedPublicKey

            val fingerprint = BitcoinUtils.computeFingerprintHex(masterPrivateKey.publicKey)

            DerivedWalletKeys(
                masterPrivateKey = masterPrivateKey,
                accountPublicKey = accountPublicKey,
                fingerprint = fingerprint
            )
        } catch (_: Exception) {
            null
        }
    }

    fun createWalletFromSeed(
        seedHex: String,
        derivationPath: String
    ): DerivedWalletKeys? {
        return try {
            val seedBytes = seedHex.hexToByteArray()
            // ByteArray overload, as in createWalletFromMnemonic: the ByteVector one copies the
            // seed into an array nothing zeroes.
            val masterPrivateKey = try {
                DeterministicWallet.generate(seedBytes)
            } finally {
                seedBytes.fill(0)
            }
            val path = BitcoinUtils.parseDerivationPath(derivationPath)
            val accountPublicKey = masterPrivateKey.derivePrivateKey(path).extendedPublicKey

            val fingerprint = BitcoinUtils.computeFingerprintHex(masterPrivateKey.publicKey)

            DerivedWalletKeys(
                masterPrivateKey = masterPrivateKey,
                accountPublicKey = accountPublicKey,
                fingerprint = fingerprint
            )
        } catch (e: Exception) {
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

    fun checkAddressBelongsToWallet(
        address: String,
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        scriptType: ScriptType,
        isTestnet: Boolean = false,
        scanRange: Int = WalletConstants.SINGLE_SIG_ADDRESS_GAP
    ): AddressCheckResult? = addressService.checkAddressBelongsToWallet(address, accountPublicKey, scriptType, isTestnet, scanRange)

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
