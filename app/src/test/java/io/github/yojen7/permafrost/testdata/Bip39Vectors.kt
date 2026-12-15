package io.github.yojen7.permafrost.testdata

import io.github.yojen7.permafrost.vendortest.json.jsonArray
import io.github.yojen7.permafrost.vendortest.json.jsonObject
import io.github.yojen7.permafrost.vendortest.json.jsonPrimitive
import io.github.yojen7.permafrost.btc.TestHelpers

/**
 * The 24 English test vectors of BIP-39 (passphrase "TREZOR"), from bitcoin-kmp's vendored test
 * resources (`app/src/bitcoin-kmp/commonTest/resources/bip39/vectors.json`, byte-identical to the
 * BIP's own file): entropy, mnemonic, seed and master xprv.
 */
object Bip39Vectors {
    class Vector(val entropy: ByteArray, val mnemonic: String, val seed: ByteArray, val xprv: String) {
        val words: List<String> get() = mnemonic.split(" ")
    }

    const val PASSPHRASE = "TREZOR"

    val english: List<Vector> by lazy {
        TestHelpers.readResourceAsJson("bip39/vectors.json").jsonObject.getValue("english").jsonArray.map {
            val v = it.jsonArray.map { e -> e.jsonPrimitive.content }
            Vector(hex(v[0]), v[1], hex(v[2]), v[3])
        }
    }

    fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
