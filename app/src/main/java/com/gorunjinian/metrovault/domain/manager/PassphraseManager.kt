package com.gorunjinian.metrovault.domain.manager

import com.gorunjinian.metrovault.domain.service.bitcoin.SeedTextRules
import com.gorunjinian.metrovault.core.crypto.SecureSeedCache
import com.gorunjinian.metrovault.core.logging.AppLog
import com.gorunjinian.metrovault.core.storage.SecureStorage
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Manages passphrase input and session seed caching.
 *
 * Session seeds are cached by keyId (not walletId) because:
 * - The seed is fundamentally tied to a key (mnemonic + passphrase), not a wallet
 * - Multiple wallets can share the same key
 * 
 * Security model:
 * - Passphrases are never stored on disk: a key's stored seed is its mnemonic's alone
 * - A wallet with a passphrase asks for it each time it opens; the session seed is computed from
 *   mnemonic + passphrase, and kept only when it gives the wallet's master fingerprint
 * - Seeds are held in SecureSeedCache for the duration of the session
 * - All seeds are wiped when session ends or app backgrounds
 */
class PassphraseManager(
    private val secureStorage: SecureStorage,
    private val bitcoinService: BitcoinService
) {
    companion object {
        private const val TAG = "PassphraseManager"

        /** What a passphrase entry says when the wallet's key can't be read. */
        private const val UNREADABLE = "This wallet's key couldn't be read."

        /**
         * Why a passphrase that gives master fingerprint [entered] doesn't open the wallet whose
         * fingerprint is [expected]; null when they are the same. A mistyped passphrase opens
         * another, empty wallet, so it is refused, showing both.
         */
        internal fun fingerprintMismatch(entered: String, expected: String): String? =
            if (entered.equals(expected, ignoreCase = true)) null
            else "This passphrase gives master fingerprint ${entered.uppercase()}, but this wallet's is " +
                "${expected.uppercase()}. Check for a typo: another passphrase opens another wallet."
    }

    /** Session seeds, keyed by keyId */
    private val sessionSeeds = SecureSeedCache()

    /** Whether a wallet with a passphrase has none entered this session. */
    fun needsPassphraseInput(walletId: String, isDecoyMode: Boolean): Boolean {
        val metadata = secureStorage.loadWalletMetadata(walletId, isDecoyMode) ?: return false
        val keyId = metadata.keyIds.firstOrNull() ?: return false
        return metadata.hasPassphrase && !sessionSeeds.containsKey(keyId)
    }

    /**
     * Sets the session seed for a wallet's key from the entered passphrase, when it gives the
     * wallet's master fingerprint. Otherwise nothing is kept and the refusal is returned
     * ([fingerprintMismatch]), so a mistyped passphrase never opens another wallet under this
     * wallet's name.
     *
     * @param walletId Wallet ID
     * @param passphrase User-entered passphrase
     * @return null when the seed is set; why not otherwise
     */
    suspend fun setWalletPassphrase(walletId: String, passphrase: String, isDecoyMode: Boolean): String? {
        // Read when the user acts: if the session ends while the seed is
        // derived, the seed is not kept
        val since = sessionSeeds.clearCount()
        return withContext(Dispatchers.IO) {
            val metadata = secureStorage.loadWalletMetadata(walletId, isDecoyMode) ?: return@withContext UNREADABLE
            val keyId = metadata.keyIds.firstOrNull() ?: return@withContext UNREADABLE
            val walletKey = secureStorage.loadWalletKey(keyId, isDecoyMode) ?: return@withContext UNREADABLE
            val mnemonic = walletKey.mnemonic.split(" ")

            val seedBytes = SeedTextRules.toSeed(mnemonic, passphrase)
            try {
                val seedHex = seedBytes.toHexString()
                val entered = bitcoinService.calculateFingerprintFromSeed(seedHex)
                    ?: return@withContext UNREADABLE
                fingerprintMismatch(entered, metadata.masterFingerprint)?.let { return@withContext it }
                storeSessionSeed(keyId, seedHex, since)
                null
            } finally {
                seedBytes.fill(0)
            }
        }
    }

    private fun storeSessionSeed(keyId: String, seedHex: String, since: Long) {
        if (sessionSeeds.store(keyId, seedHex, since)) {
            AppLog.d(TAG) { "Session seed activated" }
        } else {
            AppLog.d(TAG) { "Session ended while the seed was derived - not kept" }
        }
    }

    /**
     * Gets the session seed for a wallet's key (if passphrase was entered this session).
     */
    fun getSessionSeed(walletId: String, isDecoyMode: Boolean): String? {
        val metadata = secureStorage.loadWalletMetadata(walletId, isDecoyMode) ?: return null
        val keyId = metadata.keyIds.firstOrNull() ?: return null
        return sessionSeeds.get(keyId)
    }

    /**
     * Calculates master fingerprint from mnemonic and passphrase.
     * Used for real-time fingerprint preview in passphrase dialogs.
     */
    fun calculateFingerprint(mnemonic: List<String>, passphrase: String): String? {
        return bitcoinService.calculateFingerprint(mnemonic, passphrase)
    }

    /**
     * Gets the mnemonic for a wallet by ID (for passphrase re-entry dialog).
     */
    suspend fun getMnemonicForWallet(walletId: String, isDecoyMode: Boolean): List<String>? = 
        withContext(Dispatchers.IO) {
            try {
                val metadata = secureStorage.loadWalletMetadata(walletId, isDecoyMode) 
                    ?: return@withContext null
                val keyId = metadata.keyIds.firstOrNull() ?: return@withContext null
                val walletKey = secureStorage.loadWalletKey(keyId, isDecoyMode) 
                    ?: return@withContext null
                walletKey.mnemonic.split(" ")
            } catch (e: Exception) {
                AppLog.e(TAG) { "Failed to get mnemonic for wallet: ${e.message}" }
                null
            }
        }

    /**
     * Clears all session seeds. Call when session ends.
     */
    fun clearAll() {
        val count = sessionSeeds.size
        sessionSeeds.clear()
        AppLog.d(TAG) { "Cleared $count session seed(s)" }
    }
}
