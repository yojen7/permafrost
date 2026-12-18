package io.github.yojen7.permafrost.signer

import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath

/**
 * One wallet's key, as the signing core is handed it. The wallet layer holds the key and wipes it;
 * the core never keeps it, and knows nothing else of the wallet, its session or its vault.
 */
interface WalletKey {
    val network: Network

    /** The wallet's account, `m/84'/coin'/account'`. */
    val accountPath: KeyPath

    /**
     * Runs [use] with the live master key under the holder's wipe lock, so a wipe waits for it;
     * null, without running it, once the key is wiped. [use] takes no other lock, does no I/O and
     * keeps neither the key nor a view of its arrays.
     */
    fun <T> withMaster(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T?

    /** False once the wallet or its session is gone: nothing signed with this key is released. */
    val isOpen: Boolean
}

enum class Network { MAINNET, TESTNET }
