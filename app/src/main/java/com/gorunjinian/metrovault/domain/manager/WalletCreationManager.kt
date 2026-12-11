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
 * Creates wallets: validates the request against the session, stores or reuses the [WalletKeys],
 * writes the metadata and display order, and publishes the new wallet to the in-memory list. There
 * is no per-vault wallet limit.
 *
 * Extracted from Wallet.kt to follow single responsibility principle. The vault (main or decoy)
 * is passed in per call, like the other managers.
 */
class WalletCreationManager(
    private val secureStorage: SecureStorage,
    private val bitcoinService: BitcoinService,
    private val passphraseManager: PassphraseManager,
    private val sessionKeyManager: SessionKeyManager,
    private val walletList: WalletListStore
) {
    companion object {
        private const val TAG = "WalletCreationManager"
    }

    /**
     * Creates a wallet from mnemonic.
     *
     * Security model:
     * - Creates a WalletKey, or reuses the one holding the same mnemonic and fingerprint
     * - A new key stores the BIP39 seed derived from mnemonic + passphrase (if saveLocally=true)
     *   or mnemonic + empty passphrase (if saveLocally=false); a reused one is upgraded to the
     *   former when this wallet saves the passphrase and the key held only the latter
     * - Passphrase never stored directly on disk
     * - hasPassphrase=true means passphrase entry required on wallet open
     *
     * @param savePassphraseLocally If false, only base seed (without passphrase) is saved,
     *        and hasPassphrase is set to require re-entry on open
     */
    suspend fun createWallet(
        name: String,
        mnemonic: List<String>,
        derivationPath: String,
        passphrase: String,
        savePassphraseLocally: Boolean,
        accountNumber: Int,
        isDecoyMode: Boolean
    ): WalletCreationResult = withContext(Dispatchers.IO) {
        try {
            if (!sessionKeyManager.isSessionActive.value) {
                return@withContext WalletCreationResult.Error(WalletCreationError.NOT_AUTHENTICATED)
            }

            if (!bitcoinService.validateMnemonic(mnemonic)) {
                return@withContext WalletCreationResult.Error(WalletCreationError.INVALID_MNEMONIC)
            }

            // Build full derivation path with account number
            val fullPath = DerivationPaths.withAccountNumber(derivationPath, accountNumber)

            // Create wallet with passphrase to get correct fingerprint
            val walletResult =
                bitcoinService.createWalletFromMnemonic(mnemonic, passphrase, fullPath)
                    ?: return@withContext WalletCreationResult.Error(WalletCreationError.WALLET_CREATION_FAILED)

            val fingerprint = walletResult.fingerprint.lowercase()

            // hasPassphrase = true only if passphrase used AND not saved locally
            // This triggers passphrase dialog on wallet open
            val requiresPassphraseEntry = passphrase.isNotEmpty() && !savePassphraseLocally

            val storedKey = storeWalletKey(mnemonic, passphrase, requiresPassphraseEntry, fingerprint, isDecoyMode)
                ?: return@withContext WalletCreationResult.Error(WalletCreationError.STORAGE_FAILED)
            val keyId = storedKey.keyId

            val metadata = WalletMetadata(
                id = UUID.randomUUID().toString(),
                name = name,
                derivationPath = fullPath,
                masterFingerprint = fingerprint,  // Normalized to lowercase
                hasPassphrase = requiresPassphraseEntry,
                createdAt = System.currentTimeMillis(),
                accounts = listOf(accountNumber),
                activeAccountNumber = accountNumber,
                keyIds = listOf(keyId)  // Reference to WalletKey
            )

            // Key material is already saved in the WalletKey above
            if (!persistNewWallet(metadata, isDecoyMode)) {
                // Undo the key step: restore a shared key this wallet rewrote, or delete a key
                // nothing else uses
                val replacedKey = storedKey.replaced
                if (replacedKey != null) {
                    secureStorage.saveWalletKey(replacedKey, isDecoyMode)
                } else {
                    secureStorage.deleteKeyIfUnreferenced(keyId, isDecoyMode)
                }
                return@withContext WalletCreationResult.Error(WalletCreationError.STORAGE_FAILED)
            }

            WalletCreationResult.Success(metadata)
        } catch (e: Exception) {
            AppLog.e(TAG, e) { "Create wallet failed: ${e.message}" }
            WalletCreationResult.Error(WalletCreationError.UNKNOWN_ERROR)
        }
    }

    /**
     * The key a new wallet uses. [replaced] is the key as it was before this creation rewrote it,
     * kept to restore it if the wallet then fails to save; null when the key wasn't rewritten.
     */
    private class StoredKey(val keyId: String, val replaced: WalletKeys? = null)

    /**
     * Stores the WalletKey for a new wallet, or reuses the one already holding [mnemonic] under
     * [fingerprint] (mnemonic + passphrase). Returns null when a write failed.
     *
     * A new key holds the full seed, or only the base seed when [requiresPassphraseEntry]. A
     * reused key may hold either, depending on the wallets already using it. When this wallet
     * opens straight from the stored seed but the key holds only the base seed, the key is given
     * the full seed: wallets that ask for the passphrase still ask for it, and deleting this
     * wallet drops the passphrase again (PassphraseManager.dropUnneededPassphrase).
     */
    private fun storeWalletKey(
        mnemonic: List<String>,
        passphrase: String,
        requiresPassphraseEntry: Boolean,
        fingerprint: String,
        isDecoyMode: Boolean
    ): StoredKey? {
        val existingKey = findExistingKey(mnemonic, fingerprint, isDecoyMode)
        return when {
            existingKey == null -> {
                // Store seed WITH passphrase (wallet ready to use), or WITHOUT it when it must be
                // entered on open (base seed)
                val seedPassphrase = if (requiresPassphraseEntry) "" else passphrase
                saveNewWalletKey(mnemonic, seedPassphrase, fingerprint, isDecoyMode)
                    ?.let { keyId ->
                        AppLog.d(TAG) { "Created new key" }
                        StoredKey(keyId)
                    }
            }
            requiresPassphraseEntry || passphraseManager.storedSeedMatches(existingKey, fingerprint) -> {
                AppLog.d(TAG) { "Reusing existing key for new wallet" }
                StoredKey(existingKey.keyId)
            }
            saveFullSeed(existingKey, mnemonic, passphrase, isDecoyMode) -> {
                AppLog.d(TAG) { "Reusing existing key, now holding the full seed" }
                StoredKey(existingKey.keyId, replaced = existingKey)
            }
            else -> null
        }
    }

    /**
     * The stored key for this exact [mnemonic] and [fingerprint], if any. The mnemonic is
     * compared too, so a fingerprint collision can never make a wallet share another's key.
     */
    private fun findExistingKey(mnemonic: List<String>, fingerprint: String, isDecoyMode: Boolean): WalletKeys? {
        val phrase = mnemonic.joinToString(" ")
        return secureStorage.loadAllWalletKeys(isDecoyMode).find {
            it.fingerprint.equals(fingerprint, ignoreCase = true) && it.mnemonic == phrase
        }
    }

    /**
     * Rewrites [key] to hold the full seed, [mnemonic] + [passphrase]. Returns false when the
     * write failed. The seed bytes are wiped before returning.
     */
    private fun saveFullSeed(
        key: WalletKeys,
        mnemonic: List<String>,
        passphrase: String,
        isDecoyMode: Boolean
    ): Boolean {
        val seedBytes = SeedTextRules.toSeed(mnemonic, passphrase)
        try {
            return secureStorage.saveWalletKey(key.copy(bip39Seed = seedBytes.toHexString()), isDecoyMode)
        } finally {
            seedBytes.fill(0)
        }
    }

    /**
     * Stores a new WalletKey holding [mnemonic] and the BIP39 seed derived with [seedPassphrase].
     * Returns its keyId, or null when the write failed. The seed bytes are wiped before returning.
     */
    private fun saveNewWalletKey(
        mnemonic: List<String>,
        seedPassphrase: String,
        fingerprint: String,
        isDecoyMode: Boolean
    ): String? {
        val seedBytes = SeedTextRules.toSeed(mnemonic, seedPassphrase)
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
