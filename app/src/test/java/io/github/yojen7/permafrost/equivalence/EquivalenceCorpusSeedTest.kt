package io.github.yojen7.permafrost.equivalence

import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.assertMatchesGolden
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.hex
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.katSeed
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.sha256Hex
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** The seed equivalence corpus: BIP-39 seeds, their digests, and the BIP-32 keys and addresses they give. */
class EquivalenceCorpusSeedTest {

    @Test
    fun seedsDigestsKeysAndAddressesMatchTheCorpus() {
        val rows = ArrayList<String>()
        val bitcoinService = BitcoinService()
        for (wallet in KatKit.wallets) {
            val seed = katSeed(wallet)
            val master = DeterministicWallet.generate(seed)
            try {
                val mainAcc = master.derivePrivateKey(KeyPath("m/84'/0'/0'")).extendedPublicKey
                val testAcc = master.derivePrivateKey(KeyPath("m/84'/1'/0'")).extendedPublicKey
                val mainAddr = bitcoinService.generateAddress(mainAcc, 0, false, false)!!.address
                val testAddr = bitcoinService.generateAddress(testAcc, 0, false, true)!!.address
                val fp = bitcoinService.fingerprint(seed)!!
                val hmac = io.github.yojen7.permafrost.btc.crypto.hmac("SHA-512", "Bitcoin seed".toByteArray(Charsets.US_ASCII), seed, 128)
                rows += listOf(
                    "SEED_DIGEST",
                    wallet.id,
                    sha256Hex(seed),
                    hex(Crypto.sha256(seed)),
                    hex(Crypto.hash256(seed)),
                    hex(Crypto.ripemd160(seed)),
                    hex(Crypto.hash160(seed)),
                    sha256Hex(hmac),
                    fp,
                    mainAcc.encode(DeterministicWallet.xpub),
                    testAcc.encode(DeterministicWallet.tpub),
                    mainAddr,
                    testAddr,
                ).joinToString("\t")
                hmac.fill(0)
            } finally {
                master.wipe()
                seed.fill(0)
            }
        }
        for (idx in listOf(0, 1, 8, 23)) {
            val vec = Bip39Vectors.english[idx]
            val derivedSeed = Bip39Seed.seed(vec.entropy, Bip39Vectors.PASSPHRASE.toCharArray())
            assertArrayEquals("BIP39 vector $idx seed", vec.seed, derivedSeed)
            val master = DeterministicWallet.generate(derivedSeed)
            try {
                val fp = BitcoinUtils.computeFingerprintHex(master)
                val mainAcc = master.derivePrivateKey(KeyPath("m/84'/0'/0'")).extendedPublicKey
                val testAcc = master.derivePrivateKey(KeyPath("m/84'/1'/0'")).extendedPublicKey
                val mainAddr = bitcoinService.generateAddress(mainAcc, 0, false, false)!!.address
                val testAddr = bitcoinService.generateAddress(testAcc, 0, false, true)!!.address
                val hmac = io.github.yojen7.permafrost.btc.crypto.hmac("SHA-512", "Bitcoin seed".toByteArray(Charsets.US_ASCII), derivedSeed, 128)
                rows += listOf(
                    "SEED_DIGEST",
                    "bip39-$idx",
                    sha256Hex(derivedSeed),
                    hex(Crypto.sha256(derivedSeed)),
                    hex(Crypto.hash256(derivedSeed)),
                    hex(Crypto.ripemd160(derivedSeed)),
                    hex(Crypto.hash160(derivedSeed)),
                    sha256Hex(hmac),
                    fp,
                    mainAcc.encode(DeterministicWallet.xpub),
                    testAcc.encode(DeterministicWallet.tpub),
                    mainAddr,
                    testAddr,
                ).joinToString("\t")
                hmac.fill(0)
            } finally {
                master.wipe()
                derivedSeed.fill(0)
            }
        }
        assertMatchesGolden("seed-corpus.tsv", rows)
    }
}
