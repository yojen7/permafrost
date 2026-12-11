package com.gorunjinian.metrovault.domain.service.bitcoin

import com.gorunjinian.metrovault.core.logging.AppLog
import com.gorunjinian.vaultovich.Descriptor
import com.gorunjinian.vaultovich.DescriptorExtensions
import com.gorunjinian.vaultovich.DeterministicWallet
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.vaultovich.ScriptType
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils

/**
 * Service responsible for encoding extended keys and generating descriptors.
 * Handles xpub encoding with proper prefixes and descriptor generation; it encodes no private key.
 */
class KeyEncodingService {

    companion object {
        private const val TAG = "KeyEncodingService"
    }

    /**
     * Gets the account extended public key encoded with appropriate prefix.
     * @param isTestnet Whether to use testnet prefixes (tpub/upub/vpub)
     */
    fun getAccountXpub(
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        scriptType: ScriptType,
        isTestnet: Boolean = false
    ): String {
        val prefix = getPublicKeyPrefix(scriptType, isTestnet)
        return accountPublicKey.encode(prefix)
    }

    /** Encodes an account public key using standard BIP32 xpub/tpub version bytes. */
    fun getStandardAccountXpub(
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        isTestnet: Boolean = false
    ): String = encodeBip32Public(accountPublicKey, isTestnet)

    /**
     * Gets the extended public key for a specific account number.
     * Handles account derivation and encoding in one step.
     *
     * @param masterPrivateKey The master private key (at depth 0)
     * @param baseDerivationPath Base derivation path for the wallet
     * @param accountNumber Account number to derive key for
     * @param scriptType Script type for determining prefix
     * @param isTestnet Whether to use testnet prefixes
     * @return Extended public key string (xpub/ypub/zpub etc), or empty string on error
     */
    fun getXpubForAccount(
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        baseDerivationPath: String,
        accountNumber: Int,
        scriptType: ScriptType,
        isTestnet: Boolean = false
    ): String {
        return try {
            val accountPath = DerivationPaths.withAccountNumber(baseDerivationPath, accountNumber)
            val accountPrivateKey = masterPrivateKey.derivePrivateKey(accountPath)
            val accountPublicKey = accountPrivateKey.extendedPublicKey
            getAccountXpub(accountPublicKey, scriptType, isTestnet)
        } catch (_: Exception) {
            AppLog.e(TAG) { "Failed to derive xpub for account $accountNumber" }
            ""
        }
    }

    /**
     * Gets the wallet descriptors using the Descriptor library.
     *
     * @param isTestnet Whether to use testnet chain hash
     * @return Pair of (receive descriptor, change descriptor) with checksums, or null on failure
     */
    fun getWalletDescriptors(
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean = false
    ): Pair<String, String>? {
        return try {
            val chainHash = BitcoinUtils.getChainHash(isTestnet)
            Descriptor.BIP84Descriptors(chainHash, masterPrivateKey)
        } catch (_: Exception) {
            AppLog.e(TAG) { "Failed to generate wallet descriptors" }
            null
        }
    }

    /**
     * Gets a unified output descriptor for the wallet with multipath syntax.
     * Compatible with Sparrow, Bitcoin Core, and other modern wallets.
     *
     * @param fingerprint Master fingerprint as hex string
     * @param accountPath Account derivation path (e.g., "m/84'/0'/0'")
     * @param accountPublicKey Account-level extended public key
     * @param scriptType Script type for the wallet
     * @param isTestnet Whether to use testnet key prefixes
     * @return Unified descriptor string with checksum
     */
    fun getWalletDescriptor(
        fingerprint: String,
        accountPath: String,
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        scriptType: ScriptType,
        isTestnet: Boolean = false
    ): String {
        val fp = fingerprint.toLongOrNull(16) ?: 0L
        val xpub = encodeBip32Public(accountPublicKey, isTestnet)
        return DescriptorExtensions.getUnifiedDescriptor(fp, accountPath, xpub, scriptType)
    }

    /**
     * Gets the unified output descriptor for a specific account number.
     * Uses multipath syntax compatible with Sparrow, Bitcoin Core, etc.
     *
     * @param fingerprint Master fingerprint as hex string
     * @param masterPrivateKey The master private key (at depth 0)
     * @param baseDerivationPath Base derivation path for the wallet
     * @param accountNumber Account number to derive descriptor for
     * @param scriptType Script type for the wallet
     * @param isTestnet Whether to use testnet key prefixes
     * @return Descriptor string with checksum, or empty string on error
     */
    fun getUnifiedDescriptorForAccount(
        fingerprint: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        baseDerivationPath: String,
        accountNumber: Int,
        scriptType: ScriptType,
        isTestnet: Boolean = false
    ): String {
        return try {
            val accountPath = DerivationPaths.withAccountNumber(baseDerivationPath, accountNumber)
            val accountPrivateKey = masterPrivateKey.derivePrivateKey(accountPath)
            val accountPublicKey = accountPrivateKey.extendedPublicKey
            getWalletDescriptor(fingerprint, accountPath, accountPublicKey, scriptType, isTestnet)
        } catch (_: Exception) {
            AppLog.e(TAG) { "Failed to generate unified descriptor for account $accountNumber" }
            ""
        }
    }

    // ==================== BIP48 Multisig Key Encoding ====================

    /**
     * Gets the BIP48 extended public key encoded with Zpub/Vpub/Ypub/Upub prefix.
     *
     * @param accountPublicKey Extended public key at BIP48 path (m/48'/coin'/account'/script_type')
     * @param bip48ScriptType BIP48 script type (P2WSH or P2SH-P2WSH)
     * @param isTestnet Whether to use testnet prefixes
     * @return Zpub/Vpub (P2WSH) or Ypub/Upub (P2SH-P2WSH) encoded string
     */
    fun getBip48Xpub(
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        bip48ScriptType: DerivationPaths.Bip48ScriptType,
        isTestnet: Boolean = false
    ): String {
        val prefix = getBip48PublicKeyPrefix(bip48ScriptType, isTestnet)
        return accountPublicKey.encode(prefix)
    }

    /**
     * Gets the BIP48 extended public key for a specific account number.
     * Handles derivation and encoding in one step.
     *
     * @param masterPrivateKey The master private key (at depth 0)
     * @param accountNumber Account number to derive key for
     * @param bip48ScriptType BIP48 script type (P2WSH or P2SH-P2WSH)
     * @param isTestnet Whether to use testnet prefixes
     * @return Zpub/Vpub (P2WSH) or Ypub/Upub (P2SH-P2WSH) encoded string, or empty on error
     */
    fun getBip48XpubForAccount(
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        accountNumber: Int,
        bip48ScriptType: DerivationPaths.Bip48ScriptType,
        isTestnet: Boolean = false
    ): String {
        return try {
            val bip48Path = DerivationPaths.bip48(accountNumber, bip48ScriptType, isTestnet)
            val accountPrivateKey = masterPrivateKey.derivePrivateKey(bip48Path)
            val accountPublicKey = accountPrivateKey.extendedPublicKey
            getBip48Xpub(accountPublicKey, bip48ScriptType, isTestnet)
        } catch (_: Exception) {
            AppLog.e(TAG) { "Failed to derive BIP48 xpub for account $accountNumber" }
            ""
        }
    }


    /**
     * Gets the BIP48 key expression this device contributes to a multisig wallet:
     * `[fingerprint/48h/coin'h/account'h/script'h]xpub`, the BIP-380 KEY expression with key origin.
     * This is what a coordinator takes as a cosigner key. It is deliberately not wrapped in `wsh()`:
     * BIP-382 requires `wsh()` to wrap a script expression such as `sortedmulti`, so the wallet
     * descriptor can only be built once every cosigner's key is known.
     *
     * @param fingerprint Master fingerprint as hex string
     * @param masterPrivateKey The master private key (at depth 0)
     * @param accountNumber Account number to derive the key for
     * @param bip48ScriptType BIP48 script type (P2WSH or P2SH-P2WSH), which selects the path
     * @param isTestnet Whether to use testnet prefixes
     * @return Key expression, or empty string on error
     */
    fun getBip48KeyExpressionForAccount(
        fingerprint: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        accountNumber: Int,
        bip48ScriptType: DerivationPaths.Bip48ScriptType,
        isTestnet: Boolean = false
    ): String {
        return try {
            val bip48Path = DerivationPaths.bip48(accountNumber, bip48ScriptType, isTestnet)
            val accountPrivateKey = masterPrivateKey.derivePrivateKey(bip48Path)
            val accountPublicKey = accountPrivateKey.extendedPublicKey
            val xpub = encodeBip32Public(accountPublicKey, isTestnet)
            val fp = fingerprint.toLongOrNull(16) ?: 0L
            DescriptorExtensions.getBip48KeyExpression(fp, bip48Path, xpub)
        } catch (_: Exception) {
            AppLog.e(TAG) { "Failed to generate BIP48 key expression for account $accountNumber" }
            ""
        }
    }

    /**
     * Get BIP48 public key prefix based on script type and network.
     */
    private fun getBip48PublicKeyPrefix(bip48ScriptType: DerivationPaths.Bip48ScriptType, isTestnet: Boolean): Int {
        return when (bip48ScriptType) {
            DerivationPaths.Bip48ScriptType.P2WSH -> {
                if (isTestnet) DeterministicWallet.Vpub else DeterministicWallet.Zpub
            }
            DerivationPaths.Bip48ScriptType.P2SH_P2WSH -> {
                if (isTestnet) DeterministicWallet.Upub else DeterministicWallet.Ypub
            }
        }
    }

    // ==================== Private Helpers ====================

    // vaultovich's descriptor builders refuse private keys by design, and Permafrost exports none:
    // no xprv, no spending descriptor, no root key. Every encoder here is a public one.

    // Descriptors always carry BIP32-format inner keys (xpub/tpub) regardless of
    // script type — the wrapper (wpkh/sh/wsh/tr) conveys the script type. SLIP132 prefixes
    // (zpub/Zpub/etc.) are reserved for the standalone Account Keys export.
    private fun encodeBip32Public(key: DeterministicWallet.ExtendedPublicKey, isTestnet: Boolean): String =
        key.encode(if (isTestnet) DeterministicWallet.tpub else DeterministicWallet.xpub)

    private fun getPublicKeyPrefix(scriptType: ScriptType, isTestnet: Boolean): Int {
        return if (isTestnet) {
            when (scriptType) {
                ScriptType.P2PKH -> DeterministicWallet.tpub
                ScriptType.P2SH_P2WPKH -> DeterministicWallet.upub
                ScriptType.P2WPKH -> DeterministicWallet.vpub
                ScriptType.P2TR -> DeterministicWallet.tpub
            }
        } else {
            when (scriptType) {
                ScriptType.P2PKH -> DeterministicWallet.xpub
                ScriptType.P2SH_P2WPKH -> DeterministicWallet.ypub
                ScriptType.P2WPKH -> DeterministicWallet.zpub
                ScriptType.P2TR -> DeterministicWallet.xpub
            }
        }
    }
}
