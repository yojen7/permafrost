package com.gorunjinian.metrovault.domain.manager

import com.gorunjinian.metrovault.core.run.Dispatch
import com.gorunjinian.metrovault.core.run.withContext
import com.gorunjinian.metrovault.domain.service.bitcoin.SeedTextRules
import com.gorunjinian.metrovault.core.crypto.SecureSeedCache
import com.gorunjinian.metrovault.core.storage.Sessions
import com.gorunjinian.metrovault.core.storage.StoredWallet
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService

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
    private val sessions: Sessions,
    private val bitcoinService: BitcoinService
) {
    companion object {
        /** What a passphrase entry says when the wallet's key can't be read. */
        private const val UNREADABLE = "This wallet's key couldn't be read."

        /** What a passphrase entry says when the app locked while it was checked: nothing was kept. */
        internal const val LOCKED_MEANWHILE = "The app locked while this passphrase was checked, so it wasn't kept."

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

    /** The open vault's wallet, when it is [walletId]. */
    private fun stored(walletId: String): StoredWallet? =
        sessions.current()?.wallet()?.takeIf { it.metadata.id == walletId }

    /** Whether a wallet with a passphrase has none entered this session. */
    fun needsPassphraseInput(walletId: String): Boolean {
        val stored = stored(walletId) ?: return false
        return stored.metadata.hasPassphrase && !sessionSeeds.containsKey(stored.keys.keyId)
    }

    /**
     * Sets the session seed for a wallet's key from the entered passphrase, when it gives the
     * wallet's master fingerprint. Otherwise nothing is kept and the refusal is returned
     * ([fingerprintMismatch]), so a mistyped passphrase never opens another wallet under this
     * wallet's name.
     *
     * The seed is not kept either when the session ends while it is derived (every pause locks
     * the app); that is refused too ([LOCKED_MEANWHILE]), so no caller goes on as if it were set.
     *
     * @param walletId Wallet ID
     * @param passphrase User-entered passphrase
     * @return null when the seed is set; why not otherwise
     */
    suspend fun setWalletPassphrase(walletId: String, passphrase: String): String? {
        // Read when the user acts: if the session ends while the seed is
        // derived, the seed is not kept
        val since = sessionSeeds.clearCount()
        return withContext(Dispatch.background) {
            val stored = stored(walletId) ?: return@withContext UNREADABLE
            val metadata = stored.metadata
            val keyId = stored.keys.keyId
            val mnemonic = stored.keys.mnemonic.split(" ")

            val seedBytes = SeedTextRules.toSeed(mnemonic, passphrase)
            try {
                val seedHex = seedBytes.toHexString()
                val entered = bitcoinService.calculateFingerprintFromSeed(seedHex)
                    ?: return@withContext UNREADABLE
                fingerprintMismatch(entered, metadata.masterFingerprint)?.let { return@withContext it }
                // Not kept when the session ended meanwhile, and then not reported as set
                if (sessionSeeds.store(keyId, seedHex, since)) null else LOCKED_MEANWHILE
            } finally {
                seedBytes.fill(0)
            }
        }
    }

    /**
     * Gets the session seed for a wallet's key (if passphrase was entered this session).
     */
    fun getSessionSeed(walletId: String): String? {
        val keyId = stored(walletId)?.keys?.keyId ?: return null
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
    suspend fun getMnemonicForWallet(walletId: String): List<String>? =
        withContext(Dispatch.background) {
            stored(walletId)?.keys?.mnemonic?.split(" ")
        }

    /**
     * Clears all session seeds. Call when session ends.
     */
    fun clearAll() {
        sessionSeeds.clear()
    }
}
