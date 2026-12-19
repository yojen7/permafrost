package io.github.yojen7.permafrost.equivalence

import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed

/** A [KatKit] wallet's entropy, read from its words by the app's own BIP-39 code. */
internal fun katEntropy(wallet: KatKit.Wallet): ByteArray {
    val words = wallet.mnemonic.split(" ")
    val indexes = IntArray(words.size) { Bip39Seed.indexOf(words[it].toCharArray()) }
    return try {
        checkNotNull(Bip39Seed.entropy(indexes)) { wallet.id }
    } finally {
        indexes.fill(0)
    }
}
