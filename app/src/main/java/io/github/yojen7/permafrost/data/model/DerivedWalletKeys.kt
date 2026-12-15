package io.github.yojen7.permafrost.data.model

import io.github.yojen7.permafrost.domain.service.bitcoin.MasterKey
import io.github.yojen7.permafrost.btc.DeterministicWallet

/**
 * Result of wallet key derivation operations.
 *
 * Contains the derived BIP32 keys and fingerprint needed to set up a new wallet.
 * This is the output of deriving keys from a seed.
 *
 * @property master The BIP32 master key derived from the seed; whoever keeps it wipes it
 * @property accountPublicKey The account-level public key for address generation
 * @property fingerprint 8-character hex string identifying the master key (first 4 bytes of hash160)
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
