package com.gorunjinian.metrovault.data.repository

import com.gorunjinian.metrovault.core.storage.SecureStorage
import com.gorunjinian.metrovault.data.model.WalletState
import com.gorunjinian.metrovault.domain.manager.PassphraseManager
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Repository for wallet persistence and state management.
 * Handles loading, creating, deleting, and managing wallet metadata and keys.
 *
 * Responsibilities:
 * - Load wallet metadata from secure storage
 * - Persist wallet metadata changes
 * - Manage wallet order
 * - Load wallet keys into memory
 * - Clean up wallet state on deletion
 * - Synchronize in-memory state with storage
 */
class WalletRepository(
    private val secureStorage: SecureStorage,
    private val bitcoinService: BitcoinService,
    private val passphraseManager: PassphraseManager,

    // References to Wallet.kt's shared state
    private val walletStates: ConcurrentHashMap<String, WalletState>,
    private val walletList: WalletListStore,
    // Lambda to get current isDecoyMode state (dynamic)
    private val getIsDecoyMode: () -> Boolean
) {

    /**
     * Loads wallet metadata list for display.
     * Fast operation (<10ms) - no decryption needed for metadata.
     */
    suspend fun loadWalletList(): Boolean = withContext(Dispatchers.IO) {
        try {
            val list = secureStorage.loadAllWalletMetadata(getIsDecoyMode())
            walletList.replaceAll(list)
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Loads a wallet fully into memory:
     * - Loads WalletKey material
     * - Determines which BIP39 seed to use (from passphrase or stored)
     * - Creates wallet from seed
     * - Stores WalletState in memory
     *
     * @param walletId Wallet to load
     * @return Pair of (success, loadedState or null)
     */
    suspend fun loadWalletFull(walletId: String): Pair<Boolean, WalletState?> =
        withContext(Dispatchers.IO) {
            try {
                val metadata = secureStorage.loadWalletMetadata(walletId, getIsDecoyMode())
                    ?: return@withContext Pair(false, null)

                // Load key material from WalletKey (a wallet has exactly one keyId)
                val keyId = metadata.keyIds.firstOrNull()
                if (keyId == null) {
                    return@withContext Pair(false, null)
                }

                val walletKey = secureStorage.loadWalletKey(keyId, getIsDecoyMode())
                if (walletKey == null) {
                    return@withContext Pair(false, null)
                }

                // Which BIP39 seed: a wallet with a passphrase opens only from the session seed
                // (mnemonic + the passphrase entered this visit); one without, from the stored seed
                val seedToUse = if (metadata.hasPassphrase) {
                    passphraseManager.getSessionSeed(walletId, getIsDecoyMode()) ?: run {
                        return@withContext Pair(false, null)
                    }
                } else {
                    walletKey.bip39Seed
                }

                // Use active account's derivation path
                val derivationPath = metadata.getActiveDerivationPath()

                // Load wallet from pre-computed seed (fast - skips PBKDF2)
                val walletResult = bitcoinService.createWalletFromSeed(seedToUse, derivationPath)
                    ?: return@withContext Pair(false, null)

                // The seed must be this wallet's: another one would show another wallet's keys
                // and addresses under this wallet's name
                if (!walletResult.fingerprint.equals(metadata.masterFingerprint, ignoreCase = true)) {
                    return@withContext Pair(false, null)
                }

                val walletState = WalletState(
                    name = metadata.name,
                    derivationPath = derivationPath,
                    fingerprint = walletResult.fingerprint,
                    masterPrivateKey = walletResult.masterPrivateKey,
                    accountPublicKey = walletResult.accountPublicKey
                )

                walletStates[walletId] = walletState
                Pair(true, walletState)
            } catch (e: Exception) {
                Pair(false, null)
            }
        }

    /**
     * Gets the current active wallet state.
     * Returns null if no wallet is active.
     */
    fun getActiveWalletState(activeWalletId: String?): WalletState? =
        activeWalletId?.let { walletStates[it] }

    /**
     * Deletes a wallet and its associated keys from storage.
     * Unloads the wallet from memory first.
     * Cleans up keys that are no longer referenced by any wallet.
     */
    suspend fun deleteWallet(walletId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            // Get metadata before deletion to check keyIds
            val metadata = secureStorage.loadWalletMetadata(walletId, getIsDecoyMode())
            val keyIds = metadata?.keyIds ?: emptyList()

            unloadWallet(walletId)
            walletList.remove(walletId)

            // Delete wallet (metadata and secrets)
            val deleted = secureStorage.deleteWallet(walletId, getIsDecoyMode())

            // Delete keys no wallet references any more
            for (keyId in keyIds) {
                secureStorage.deleteKeyIfUnreferenced(keyId, getIsDecoyMode())
            }

            deleted
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Renames a wallet.
     * Updates both storage and in-memory state.
     */
    suspend fun renameWallet(walletId: String, newName: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val metadata = walletList.find(walletId) ?: return@withContext false

                val updated = metadata.copy(name = newName)
                if (secureStorage.updateWalletMetadata(updated, getIsDecoyMode())) {
                    walletList.replace(updated)
                    walletStates[walletId]?.rename(newName)
                    true
                } else false
            } catch (e: Exception) {
                false
            }
        }

    /**
     * Unloads a single wallet from memory.
     * Wipes sensitive data (keys, mnemonic).
     * Clears active wallet if this was the active wallet.
     */
    fun unloadWallet(walletId: String) {
        walletStates[walletId]?.wipe()
        walletStates.remove(walletId)
    }

    /**
     * Wipes all wallet keys from memory but keeps metadata list.
     * Use when navigating away from wallet screens (security).
     * Resets RAM to same state as fresh app launch.
     */
    fun unloadAllWalletKeys() {
        val count = walletStates.size
        walletStates.values.forEach { it.wipe() }
        walletStates.clear()
        passphraseManager.clearAll()  // Clear all passphrase-derived seeds
    }

    /**
     * Full session wipe - clears both keys AND metadata.
     * Use for lock/logout/emergency wipe.
     */
    fun unloadAllWallets() {
        val keyCount = walletStates.size
        val metadataCount = walletList.current.size
        walletStates.values.forEach { it.wipe() }
        walletStates.clear()
        walletList.clear()
    }

}