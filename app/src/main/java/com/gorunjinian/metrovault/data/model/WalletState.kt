package com.gorunjinian.metrovault.data.model

import com.gorunjinian.vaultovich.DeterministicWallet

/**
 * Represents a Bitcoin wallet's in-memory runtime state.
 * Its keys exist ONLY in volatile RAM; the seed words are not kept here, since nothing shows them.
 * Nothing is persisted to disk except through SecureStorage.
 */
class WalletState(
    @Volatile var name: String,
    val derivationPath: String,
    val fingerprint: String,
    private var masterPrivateKey: DeterministicWallet.ExtendedPrivateKey?,
    private var accountPrivateKey: DeterministicWallet.ExtendedPrivateKey?,
    private var accountPublicKey: DeterministicWallet.ExtendedPublicKey?
) {
    private val lock = Any()
    @Volatile private var isWiped = false

    fun getMasterPrivateKey(): DeterministicWallet.ExtendedPrivateKey? = synchronized(lock) {
        checkNotWiped()
        masterPrivateKey
    }

    fun getAccountPrivateKey(): DeterministicWallet.ExtendedPrivateKey? = synchronized(lock) {
        checkNotWiped()
        accountPrivateKey
    }

    fun getAccountPublicKey(): DeterministicWallet.ExtendedPublicKey? = synchronized(lock) {
        checkNotWiped()
        accountPublicKey
    }

    private fun checkNotWiped() {
        if (isWiped) throw IllegalStateException("WalletState has been wiped")
    }

    fun wipe() = synchronized(lock) {
        if (!isWiped) {
            masterPrivateKey = null
            accountPrivateKey = null
            accountPublicKey = null
            isWiped = true
            System.gc()
        }
    }

    fun rename(newName: String) = synchronized(lock) {
        checkNotWiped()
        this.name = newName
    }
}
