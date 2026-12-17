package io.github.yojen7.permafrost.data.model

import io.github.yojen7.permafrost.domain.service.bitcoin.MasterKey
import io.github.yojen7.permafrost.btc.DeterministicWallet

/**
 * Represents a Bitcoin wallet's in-memory runtime state.
 * Its keys exist ONLY in volatile RAM; the seed words are not kept here, since nothing shows them.
 * Nothing is persisted to disk except through the open vault session.
 *
 * [wipe] zeroes the master key where bitcoin-kmp reads it ([MasterKey]), then drops it.
 */
class WalletState(
    @Volatile var name: String,
    val derivationPath: String,
    val fingerprint: String,
    private var master: MasterKey?,
    private var accountPublicKey: DeterministicWallet.ExtendedPublicKey?
) {
    private val lock = Any()
    @Volatile private var wiped = false

    fun isWiped(): Boolean = wiped

    fun getMasterPrivateKey(): DeterministicWallet.ExtendedPrivateKey? = synchronized(lock) {
        if (wiped) null else master?.key
    }

    /**
     * Borrow the live key for one synchronous derivation under the same lock as [wipe].
     * Do not retain the key or return a view of its backing arrays.
     * The use block must acquire no other lock and perform no I/O. A wipe waits for it to finish.
     */
    internal fun <T> withMasterPrivateKey(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T? =
        synchronized(lock) {
            if (wiped) null else master?.key?.let(use)
        }

    fun getAccountPublicKey(): DeterministicWallet.ExtendedPublicKey? = synchronized(lock) {
        if (wiped) null else accountPublicKey
    }

    private fun checkNotWiped() {
        if (wiped) throw IllegalStateException("WalletState has been wiped")
    }

    fun wipe() = wipe {}

    internal fun wipe(beforeMasterWipe: () -> Unit) = synchronized(lock) {
        if (!wiped) {
            wiped = true
            beforeMasterWipe()
            master?.wipe()
            master = null
            accountPublicKey = null
        }
    }

    fun rename(newName: String) = synchronized(lock) {
        checkNotWiped()
        this.name = newName
    }
}
