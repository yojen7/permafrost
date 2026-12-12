package com.gorunjinian.metrovault.domain.manager

import com.gorunjinian.metrovault.domain.service.bitcoin.SeedTextRules
import com.gorunjinian.metrovault.core.crypto.SessionKeyManager
import com.gorunjinian.metrovault.core.logging.AppLog
import com.gorunjinian.metrovault.core.storage.SecureStorage
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.WalletCreationError
import com.gorunjinian.metrovault.data.model.WalletCreationResult
import com.gorunjinian.metrovault.data.model.WalletKeys
import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.data.repository.WalletListStore
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Creates the vault's wallet: validates the request against the session and the one-wallet limit,
 * stores its [WalletKeys], writes the metadata and display order, and publishes the new wallet to
 * the in-memory list.
 *
 * Extracted from Wallet.kt to follow single responsibility principle. The vault (main or decoy)
 * is passed in per call, like the other managers.
 */
class WalletCreationManager(
    private val secureStorage: SecureStorage,
    private val bitcoinService: BitcoinService,
    private val sessionKeyManager: SessionKeyManager,
    private val walletList: WalletListStore
) {
    companion object {
        private const val TAG = "WalletCreationManager"
    }

    /**
     * Creates the vault's wallet from a mnemonic.
     *
     * Security model:
     * - A vault holds one wallet, so one seed: a second is refused ([WalletCreationError.VAULT_HAS_WALLET])
     * - The new WalletKey stores the BIP39 seed of the mnemonic alone (empty passphrase)
     * - The passphrase is never stored: a wallet with one (hasPassphrase=true) asks for it each
     *   time it opens, and the wallet's master fingerprint, recorded here, is what the entered
     *   passphrase must give
     */
    suspend fun createWallet(
        name: String,
        mnemonic: List<String>,
        derivationPath: String,
        passphrase: String,
        accountNumber: Int,
        isDecoyMode: Boolean
    ): WalletCreationResult = withContext(Dispatchers.IO) {
        try {
            if (!sessionKeyManager.isSessionActive.value) {
                return@withContext WalletCreationResult.Error(WalletCreationError.NOT_AUTHENTICATED)
            }

            // One seed per vault. Every stored wallet counts, a record that no longer reads too
            if (secureStorage.getWalletIds(isDecoyMode).isNotEmpty() || walletList.current.isNotEmpty()) {
                return@withContext WalletCreationResult.Error(WalletCreationError.VAULT_HAS_WALLET)
            }

            if (!bitcoinService.validateMnemonic(mnemonic)) {
                return@withContext WalletCreationResult.Error(WalletCreationError.INVALID_MNEMONIC)
            }

            // Build full derivation path with account number
            val fullPath = DerivationPaths.withAccountNumber(derivationPath, accountNumber)

            // The wallet with its passphrase, for the fingerprint the passphrase must give
            val walletResult =
                bitcoinService.createWalletFromMnemonic(mnemonic, passphrase, fullPath)
                    ?: return@withContext WalletCreationResult.Error(WalletCreationError.WALLET_CREATION_FAILED)

            val fingerprint = walletResult.fingerprint.lowercase()

            val keyId = saveNewWalletKey(mnemonic, fingerprint, isDecoyMode)
                ?: return@withContext WalletCreationResult.Error(WalletCreationError.STORAGE_FAILED)

            val metadata = WalletMetadata(
                id = UUID.randomUUID().toString(),
                name = name,
                derivationPath = fullPath,
                masterFingerprint = fingerprint,  // Normalized to lowercase
                // Asked for on every open; never saved
                hasPassphrase = passphrase.isNotEmpty(),
                createdAt = System.currentTimeMillis(),
                accounts = listOf(accountNumber),
                activeAccountNumber = accountNumber,
                keyIds = listOf(keyId)  // Reference to WalletKey
            )

            // Key material is already saved in the WalletKey above
            if (!persistNewWallet(metadata, isDecoyMode)) {
                secureStorage.deleteKeyIfUnreferenced(keyId, isDecoyMode)
                return@withContext WalletCreationResult.Error(WalletCreationError.STORAGE_FAILED)
            }

            WalletCreationResult.Success(metadata)
        } catch (e: Exception) {
            AppLog.e(TAG, e) { "Create wallet failed: ${e.message}" }
            WalletCreationResult.Error(WalletCreationError.UNKNOWN_ERROR)
        }
    }

    /**
     * Stores a new WalletKey holding [mnemonic] and its BIP39 seed without a passphrase. Returns
     * its keyId, or null when the write failed. The seed bytes are wiped before returning.
     */
    private fun saveNewWalletKey(
        mnemonic: List<String>,
        fingerprint: String,
        isDecoyMode: Boolean
    ): String? {
        val seedBytes = SeedTextRules.toSeed(mnemonic, "")
        try {
            val walletKeys = WalletKeys(
                keyId = UUID.randomUUID().toString(),
                mnemonic = mnemonic.joinToString(" "),
                bip39Seed = seedBytes.toHexString(),
                fingerprint = fingerprint,
                label = secureStorage.getNextKeyLabel(isDecoyMode)
            )
            return if (secureStorage.saveWalletKey(walletKeys, isDecoyMode)) walletKeys.keyId else null
        } finally {
            // Securely wipe seed bytes from memory
            seedBytes.fill(0)
        }
    }

    /**
     * Saves a new wallet's metadata, appends it to the stored display order and publishes it to
     * the in-memory list. Returns false, publishing nothing, when the metadata write fails.
     */
    private fun persistNewWallet(metadata: WalletMetadata, isDecoyMode: Boolean): Boolean {
        if (!secureStorage.saveWalletMetadata(metadata, isDecoyMode)) return false
        val order = secureStorage.loadWalletOrder(isDecoyMode).orEmpty() + metadata.id
        secureStorage.saveWalletOrder(order, isDecoyMode)
        walletList.add(metadata)
        return true
    }
}
