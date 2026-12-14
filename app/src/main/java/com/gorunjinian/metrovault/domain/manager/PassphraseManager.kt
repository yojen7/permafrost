package com.gorunjinian.metrovault.domain.manager

import com.gorunjinian.metrovault.core.run.Dispatch
import com.gorunjinian.metrovault.core.run.withContext
import com.gorunjinian.metrovault.domain.service.bitcoin.SeedTextRules
import com.gorunjinian.metrovault.core.crypto.SecureSeedCache
import com.gorunjinian.metrovault.core.storage.Sessions
import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.domain.service.bitcoin.Bip39Seed
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService

/**
 * Manages passphrase input and session seed caching.
 *
 * Security model:
 * - Passphrases are never stored on disk: the vault holds the wallet's entropy alone
 * - A wallet with a passphrase asks for it each time it opens; the session seed is derived from
 *   the entropy and the passphrase, and kept only when it gives the wallet's master fingerprint
 * - Seeds are held in SecureSeedCache, as bytes, for the duration of the session, by wallet id
 * - All seeds are wiped when session ends or app backgrounds
 * - The passphrase comes as a `CharArray`, only read here: its owner zeroes it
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

    /** Session seeds, keyed by wallet id (a vault holds one wallet) */
    private val sessionSeeds = SecureSeedCache()

    /** The open vault's wallet's metadata, when it is [walletId]. */
    private fun metadata(walletId: String): WalletMetadata? =
        sessions.current()?.metadata()?.takeIf { it.id == walletId }

    /** Whether a wallet with a passphrase has none entered this session. */
    fun needsPassphraseInput(walletId: String): Boolean {
        val metadata = metadata(walletId) ?: return false
        return metadata.hasPassphrase && !sessionSeeds.containsKey(walletId)
    }

    /** Whether the open vault's wallet is [walletId] and its key reads. */
    fun canReadKey(walletId: String): Boolean {
        val session = sessions.current() ?: return false
        if (session.metadata()?.id != walletId) return false
        val entropy = session.entropy() ?: return false
        entropy.fill(0)
        return true
    }

    /**
     * The seed of the open vault's wallet [walletId] with [passphrase], with its metadata, or null
     * when the wallet's key can't be read. The caller zeroes the seed.
     */
    private fun seedOf(walletId: String, passphrase: CharArray): Pair<WalletMetadata, ByteArray>? {
        val session = sessions.current() ?: return null
        val metadata = session.metadata()?.takeIf { it.id == walletId } ?: return null
        val entropy = session.entropy() ?: return null
        return try {
            metadata to Bip39Seed.seed(entropy, passphrase)
        } finally {
            entropy.fill(0)
        }
    }

    /**
     * Sets the session seed for a wallet from the entered passphrase, when it gives the
     * wallet's master fingerprint. Otherwise nothing is kept and the refusal is returned
     * ([fingerprintMismatch]), so a mistyped passphrase never opens another wallet under this
     * wallet's name.
     *
     * The seed is not kept either when the session ends while it is derived (every pause locks
     * the app); that is refused too ([LOCKED_MEANWHILE]), so no caller goes on as if it were set.
     *
     * @param walletId Wallet ID
     * @param passphrase User-entered passphrase, only read
     * @return null when the seed is set; why not otherwise
     */
    suspend fun setWalletPassphrase(walletId: String, passphrase: CharArray): String? {
        // Read when the user acts: if the session ends while the seed is
        // derived, the seed is not kept
        val since = sessionSeeds.clearCount()
        return withContext(Dispatch.background) {
            val (metadata, seed) = seedOf(walletId, passphrase) ?: return@withContext UNREADABLE
            try {
                val entered = bitcoinService.fingerprint(seed)
                    ?: return@withContext UNREADABLE
                fingerprintMismatch(entered, metadata.masterFingerprint)?.let { return@withContext it }
                // Not kept when the session ended meanwhile, and then not reported as set
                if (sessionSeeds.store(walletId, seed, since)) null else LOCKED_MEANWHILE
            } finally {
                seed.fill(0)
            }
        }
    }

    /**
     * A copy of the session seed for a wallet (if its passphrase was entered this session), which
     * the caller zeroes.
     */
    fun sessionSeed(walletId: String): ByteArray? {
        metadata(walletId) ?: return null
        return sessionSeeds.copy(walletId)
    }

    /**
     * The master fingerprint the open vault's wallet [walletId] has with [passphrase], only read:
     * the passphrase dialog's preview. Null when the key can't be read or the rules refuse the
     * passphrase ([SeedTextRules]).
     */
    fun fingerprint(walletId: String, passphrase: CharArray): String? {
        val (_, seed) = try {
            seedOf(walletId, passphrase)
        } catch (e: IllegalArgumentException) {
            null
        } ?: return null
        return try {
            bitcoinService.fingerprint(seed)
        } finally {
            seed.fill(0)
        }
    }

    /**
     * Calculates master fingerprint from mnemonic and passphrase: the import wizard's preview.
     */
    fun calculateFingerprint(mnemonic: List<String>, passphrase: String): String? {
        return bitcoinService.calculateFingerprint(mnemonic, passphrase)
    }

    /**
     * Clears all session seeds. Call when session ends.
     */
    fun clearAll() {
        sessionSeeds.clear()
    }
}
