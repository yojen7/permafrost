package io.github.yojen7.permafrost.data.model

import io.github.yojen7.permafrost.domain.service.bitcoin.MasterKey
import io.github.yojen7.permafrost.btc.DeterministicWallet

/**
 * The derived BIP32 keys and fingerprint needed to set up a new wallet.
 *
 * @property master whoever keeps it wipes it
 * @property fingerprint 8-character hex string: the first 4 bytes of hash160 of the master key
 */
class DerivedWalletKeys(
    val master: MasterKey,
    val accountPublicKey: DeterministicWallet.ExtendedPublicKey,
    val fingerprint: String
) {
    val masterPrivateKey: DeterministicWallet.ExtendedPrivateKey get() = master.key

    /** Zeroes the derived master key in place when this result is not handed over to a [WalletState]. */
    fun wipe() = master.wipe()

    override fun toString(): String = "DerivedWalletKeys(fingerprint=$fingerprint)"
}
