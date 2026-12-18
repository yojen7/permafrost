package io.github.yojen7.permafrost.data.model

import io.github.yojen7.permafrost.domain.service.bitcoin.MasterKey
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.signer.Network
import io.github.yojen7.permafrost.signer.WalletKey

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

    /**
     * This wallet's key as the signing core takes it ([WalletKey]): its network and account, and
     * the master key lent under [wipe]'s lock. Closed once this state is wiped.
     */
    fun key(): WalletKey = object : WalletKey {
        override val network = if (DerivationPaths.isTestnet(derivationPath)) Network.TESTNET else Network.MAINNET
        override val accountPath = KeyPath(derivationPath)
        override fun <T> withMaster(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T? = withMasterPrivateKey(use)
        override val isOpen: Boolean get() = !wiped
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
