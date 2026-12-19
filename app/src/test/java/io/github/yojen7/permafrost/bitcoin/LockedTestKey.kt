package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.signer.Network
import io.github.yojen7.permafrost.signer.WalletKey

/**
 * A wallet key held as the wallet layer holds one (the app's WalletState): the master key is lent
 * under the holder's lock, [wipe] takes that lock, zeroes the key and closes it, and a wiped key
 * lends nothing. The app's tests check WalletState against the same contract (MasterKeyTest).
 */
internal class LockedTestKey(private val master: DeterministicWallet.ExtendedPrivateKey, path: String) : WalletKey {
    private val lock = Any()
    @Volatile private var wiped = false

    override val network = if (path.startsWith("m/84'/1'/")) Network.TESTNET else Network.MAINNET
    override val accountPath = KeyPath(path)
    override fun <T> withMaster(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T? =
        synchronized(lock) { if (wiped) null else use(master) }
    override val isOpen: Boolean get() = !wiped

    /** The tests written against WalletState call key() for its WalletKey. */
    fun key(): WalletKey = this
    fun isWiped(): Boolean = wiped
    fun wipe() = synchronized(lock) {
        if (!wiped) {
            wiped = true
            master.wipe()
        }
    }
}
