package io.github.yojen7.permafrost.domain.service.bitcoin

import io.github.yojen7.permafrost.btc.DeterministicWallet

/** The app's owner of a BIP-32 master key. */
class MasterKey private constructor(val key: DeterministicWallet.ExtendedPrivateKey) {

    /** Zeroes the key's secret and chain code. */
    fun wipe() = key.wipe()

    companion object {
        /** The master key of the BIP-39 [seed], which is only read. */
        fun of(seed: ByteArray): MasterKey = MasterKey(DeterministicWallet.generate(seed))
    }
}
