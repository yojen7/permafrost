package io.github.yojen7.permafrost.testdata

import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.btc.MnemonicCode

/** The BIP-39 entropy of a mnemonic the tests name as text (test data only). */
object TestEntropy {
    fun of(mnemonic: String): ByteArray {
        val words = mnemonic.split(" ")
        return Bip39Seed.entropy(IntArray(words.size) { MnemonicCode.englishWordlist.indexOf(words[it]) })
            ?: throw IllegalArgumentException("not a valid mnemonic")
    }

    /** `abandon` eleven times and `about`: all-zero entropy. */
    val ABANDON_ABOUT: String = (List(11) { "abandon" } + "about").joinToString(" ")
}
