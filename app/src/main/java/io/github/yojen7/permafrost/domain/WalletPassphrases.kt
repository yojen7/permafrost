package io.github.yojen7.permafrost.domain

/**
 * What asking for a wallet's passphrases takes, as [Wallet] provides it. It is an interface of its
 * own so the asking can be tested, which a [Wallet] (it needs a Context) doesn't allow.
 */
interface WalletPassphrases {
    fun needsPassphraseInput(walletId: String): Boolean
    /** Whether the open vault's wallet [walletId] has a key that reads. */
    fun canReadKey(walletId: String): Boolean
    /**
     * Applies [passphrase] for this session; null when it gives the wallet's fingerprint, why not
     * otherwise. [passphrase] is only read; the caller zeroes it.
     */
    suspend fun setSessionPassphrase(walletId: String, passphrase: CharArray): String?
    /** The master fingerprint [passphrase] gives wallet [walletId], or null; [passphrase] is only read. */
    fun passphraseFingerprint(walletId: String, passphrase: CharArray): String?
}
