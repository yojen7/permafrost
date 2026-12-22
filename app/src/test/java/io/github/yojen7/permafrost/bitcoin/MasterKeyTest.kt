package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.crypto.hmac
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.encode
import io.github.yojen7.permafrost.btc.xprv
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The master key owns its arrays and wiping the wallet zeroes them. Constructors copy
 * caller input, and every extended-key private-key view has its own owner.
 */
class MasterKeyTest {

    private fun ByteArray.zeroed() = all { it == 0.toByte() }

    @Test
    fun `key constructors copy their inputs and private key views are independent`() {
        val bytes = ByteArray(64) { (it + 1).toByte() }
        val secret = ByteVector32(bytes, 0)
        val chain = ByteVector32(bytes, 32)
        val key = DeterministicWallet.ExtendedPrivateKey(secret, chain, 0, KeyPath.empty, 0L)
        val private = key.privateKey
        assertNotSame(secret, key.secretkeybytes)
        assertNotSame(chain, key.chaincode)
        assertNotSame(secret, private.value)
        assertNotSame(private.value, PrivateKey(secret).value)
        bytes.fill(0)
        assertTrue("the extended key owns a copy", !key.secretkeybytes.toByteArray().zeroed() && !key.chaincode.toByteArray().zeroed())
        assertTrue("the private key owns another copy", !private.value.toByteArray().zeroed())
        val extendedPublic = key.extendedPublicKey
        key.wipe()
        assertTrue(key.secretkeybytes.toByteArray().zeroed() && key.chaincode.toByteArray().zeroed())
        assertTrue(extendedPublic.chaincode.toByteArray().zeroed())
        assertTrue(!private.value.toByteArray().zeroed())
    }

    @Test
    fun `the master key is DeterministicWallet's, for every BIP-39 vector`() {
        for (v in Bip39Vectors.english) {
            val state = BitcoinService().walletFromSeed("w", v.seed, "m/84'/0'/0'")!!
            state.key().withMaster {
                assertEquals(v.mnemonic, DeterministicWallet.generate(v.seed), it)
                assertEquals(v.mnemonic, v.xprv, it.encode(DeterministicWallet.xprv))
            }!!
        }
    }

    @Test
    fun `wipe zeroes the key bitcoin-kmp reads, and the seed is left as it was`() {
        val seed = Bip39Vectors.english.first().seed
        val copy = seed.copyOf()
        val key = DeterministicWallet.generate(seed)
        key.wipe()
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertTrue(key.chaincode.toByteArray().zeroed())
        assertTrue(key.privateKey.value.toByteArray().zeroed())
        assertArrayEquals(copy, seed)
    }

    /** WalletState.wipe() reaches the library-owned arrays. */
    @Test
    fun `wiping a wallet's state zeroes its master key`() {
        val state = BitcoinService().walletFromSeed("w", Bip39Vectors.english.first().seed, "m/84'/0'/0'")!!
        val key = state.key().withMaster { it }!!
        state.wipe()
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertTrue(key.chaincode.toByteArray().zeroed())
        assertTrue(key.extendedPublicKey.chaincode.toByteArray().zeroed())
    }

    @Test
    fun `a wallet wipe waits for the complete master key operation`() {
        val state = BitcoinService().walletFromSeed("w", Bip39Vectors.english.first().seed, "m/84'/0'/0'")!!
        val key = state.key().withMaster { it }!!
        lateinit var wiping: Thread
        val held = try {
            state.key().withMaster { borrowed ->
                wiping = thread { state.wipe() }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (wiping.isAlive && wiping.state != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                    Thread.yield()
                }
                wiping.state == Thread.State.BLOCKED && state.key().isOpen &&
                    borrowed === key && !borrowed.secretkeybytes.toByteArray().zeroed()
            }
        } finally {
            wiping.join()
        }
        assertEquals(true, held)
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertNull(state.key().withMaster<Boolean> { error("used a wiped key") })
    }

    @Test
    fun `wallet wipe publishes its flag before zeroing the master`() {
        val state = BitcoinService().walletFromSeed("w", Bip39Vectors.english.first().seed, "m/84'/0'/0'")!!
        val key = state.key().withMaster { it }!!
        var observed = false
        state.wipe {
            observed = !state.key().isOpen
            assertFalse(key.secretkeybytes.toByteArray().zeroed())
        }
        assertTrue(observed)
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertTrue(key.chaincode.toByteArray().zeroed())
    }

    @Test
    fun `walletFromSeed gives what DeterministicWallet gives, and leaves the seed`() {
        val service = BitcoinService()
        for (v in Bip39Vectors.english.take(6)) {
            val seed = v.seed.copyOf()
            val got = service.walletFromSeed("w", seed, "m/84'/1'/0'")!!
            val master = DeterministicWallet.generate(v.seed)
            assertEquals(master.derivePrivateKey(KeyPath("m/84'/1'/0'")).extendedPublicKey, got.getAccountPublicKey())
            assertEquals(service.fingerprint(v.seed), got.fingerprint)
            assertArrayEquals(v.seed, seed)
            got.wipe()
        }
        assertNull(service.walletFromSeed("w", ByteArray(64), "not a path"))
    }

    @Test
    fun `hmacSha512 is HMAC-SHA512 including 127, 128 and 129 byte keys`() {
        val random = Random(512)
        val keySizes = listOf(0, 1, 64, 127, 128, 129, 256) + List(100) { random.nextInt(300) }
        for (size in keySizes) {
            val key = ByteArray(size).also(random::nextBytes)
            val data = ByteArray(random.nextInt(300)).also(random::nextBytes)
            val mac = Mac.getInstance("HmacSHA512").apply {
                init(SecretKeySpec(if (key.isEmpty()) ByteArray(1) else key, "HmacSHA512"))
            }
            // SecretKeySpec refuses an empty key; HMAC pads it with zeros, as one zero byte is
            val expected = mac.doFinal(data)
            assertArrayEquals("keySize=$size", expected, hmac("SHA-512", key, data, 128))
        }
    }

    @Test
    fun `a deliberately published account xpub outlives its private key`() {
        val state = BitcoinService().walletFromSeed("w", Bip39Vectors.english.first().seed, "m/84'/0'/0'")!!
        val account = state.getAccountPublicKey()!!
        val chain = account.chaincode.toByteArray()
        assertFalse(chain.zeroed())
        state.wipe()
        assertArrayEquals(chain, account.chaincode.toByteArray())
    }

    private val secret = """(?!public)(?:\w*(?:[sS]ecret|[pP]rivateKey|[kK]ey[bB]ytes|[cC]hain(?:code)?|[eE]ntropy|[sS]eed|[wW]ords?)|master(?:\.key)?|hmacKey|owned|entered|stored|typed|taken)(?:!!)?(?:\[[^\]]*\])?(?:\.value)?"""

    /** Every match of [pattern] in the app's and the signer's lines that are not comments: the file and the line. */
    private fun inSources(pattern: Regex): List<Pair<String, String>> =
        listOf("src/main", "../signer/src/main", "../signer/src/bitcoin-kmp/commonMain", "../signer/src/secp256k1/java").flatMap { root ->
            assertTrue("run from the app project dir, beside signer/: $root", File(root).isDirectory)
            File(root).walkTopDown().filter { it.extension in setOf("kt", "java") }.flatMap { file ->
                file.readLines().map { it.trim() }.filter { !it.startsWith("/") && !it.startsWith("*") }
                    .flatMap { line -> pattern.findAll(line).map { file.name to line } }
            }
        }

    // Text can't be wiped, and nothing the app does shows that some was made: only the sources can say
    // so, for the spellings below.
    @Test
    fun `no source turns a key, a seed or a typed word into text`() {
        val text = """[$](?:$secret\b|\{\s*(?:[\w.]+\.)?$secret\s*\})""" +
            """|\b$secret\s*\??\.\s*(?:toString|toHex|toBase58|contentToString|concatToString|joinToString|decodeToString|clone)\s*\(""" +
            """|\b(?:masterPrivateKey|privateKey|master(?:\.key)?|extended|account)(?:!!)?\??\.encode\(""" +
            """|\b(?:Hex\.encode|String)\(\s*(?:[\w.]+\.)?(?:$secret|data)\b"""
        assertEquals(emptyList<Pair<String, String>>(), inSources(Regex(text)))
    }

    // A new copy of a secret needs a wipe of its own, and no test knows of it yet. If a count grows,
    // see that the copy is wiped, and test that.
    @Test
    fun `no source copies a secret in a new place`() {
        val copy = """\b(?:(?:Extended)?PrivateKey|derivePrivateKey|SeedWords|fromOwned|PrivateKey\.fromHex|DeterministicWallet\.generate|Bip39Seed\.(?:seed|entropy|indexes))\(""" +
            """|\.privateKey\b|\.(?:entropy|indexes)\(\)|= (?:that\.)?value\.toByteArray\(|\b$secret\??\.(?:toByteArray|toCharArray|copy\w*)\("""
        assertEquals(
            "{AccountExport.kt=1, Bip39Seed.kt=1, BitcoinService.kt=4, Crypto.kt=1, DeterministicWallet.kt=30, ImportWalletViewModel.kt=4, " +
                "KnownSeeds.kt=1, LastWordScreen.kt=2, PaperBackupScreen.kt=3, PassphraseManager.kt=3, Pbkdf2.kt=1, " +
                "PrivateKey.kt=7, SecureSeedCache.kt=2, SeedWords.kt=3, SingleSigSigningScope.kt=3, VaultCrypto.kt=1, Wallet.kt=1, WalletCreationManager.kt=2, " +
                "WalletRepository.kt=2}",
            inSources(Regex(copy)).groupingBy { it.first }.eachCount().toSortedMap().toString(),
        )
    }
}
