package com.gorunjinian.metrovault.domain

/**
 * What asking for a wallet's passphrases takes, as [Wallet] provides it. It is an interface of its
 * own so the asking can be tested, which a [Wallet] (it needs a Context) doesn't allow.
 */
interface WalletPassphrases {
    fun needsPassphraseInput(walletId: String): Boolean
    suspend fun getMnemonicForWallet(walletId: String): List<String>?
    /** Applies [passphrase] for this session; null when it gives the wallet's fingerprint, why not otherwise. */
    suspend fun setSessionPassphrase(walletId: String, passphrase: String): String?
    fun calculateFingerprint(mnemonic: List<String>, passphrase: String): String?
}
