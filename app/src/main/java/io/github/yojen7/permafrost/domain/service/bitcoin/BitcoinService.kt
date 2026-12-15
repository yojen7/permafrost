package io.github.yojen7.permafrost.domain.service.bitcoin

import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.data.model.BitcoinAddress
import io.github.yojen7.permafrost.data.model.DerivedWalletKeys
import io.github.yojen7.permafrost.data.model.PsbtDetails
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.data.model.SigningRefusal
import io.github.yojen7.permafrost.data.model.SigningResult
import io.github.yojen7.permafrost.domain.service.psbt.PsbtService
import io.github.yojen7.permafrost.domain.service.psbt.SingleSigSigningScope
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.btc.utils.Either

/**
 * Facade service for all Bitcoin-related operations.
 * Delegates to focused services for specific functionality:
 * - Bip39Seed and MasterKey: the seed and the master key, in arrays that are zeroed
 * - AddressService: Address generation and verification
 * - KeyEncodingService: Extended key encoding and descriptors
 * - PsbtService: PSBT parsing and signing
 *
 * This class maintains backward compatibility with existing callers.
 */
@Suppress("unused")
class BitcoinService {

    // Delegate services
    private val addressService = AddressService()
    private val psbtService = PsbtService()

    // ==================== Seeds ====================

    /**
     * The master fingerprint of BIP-39 [entropy] with [passphrase], both only read; null when the
     * rules refuse the passphrase ([SeedTextRules]) or on error. The seed is zeroed before returning.
     */
    fun fingerprint(entropy: ByteArray, passphrase: CharArray): String? {
        val seed = try {
            Bip39Seed.seed(entropy, passphrase)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return try {
            fingerprint(seed)
        } finally {
            seed.fill(0)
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
            val account = master.key.derivePrivateKey(path)
            val accountPublicKey = try {
                account.publishExtendedPublicKey()
            } finally {
                account.wipe()
            }
            val fingerprint = BitcoinUtils.computeFingerprintHex(master.key.publicKey)
            DerivedWalletKeys(master = master, accountPublicKey = accountPublicKey, fingerprint = fingerprint)
        } catch (e: Exception) {
            master.wipe()
            null
        } catch (e: Throwable) {
            master.wipe()
            throw e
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
        releaseRefusal: () -> SigningRefusal? = { null },
    ): Either<SigningRefusal, SigningResult> =
        psbtService.signPsbt(psbtBase64, masterPrivateKey, isTestnet, scope, releaseRefusal)

    fun signingRefusal(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): SigningRefusal? = psbtService.signingRefusal(psbtBase64, masterPrivateKey, isTestnet, scope)

    fun getPsbtDetails(psbtBase64: String, isTestnet: Boolean = false): PsbtDetails? =
        psbtService.getPsbtDetails(psbtBase64, isTestnet)
}
