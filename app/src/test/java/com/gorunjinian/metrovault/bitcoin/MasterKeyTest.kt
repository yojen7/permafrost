package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.core.crypto.KeyDerivation
import com.gorunjinian.metrovault.data.model.WalletState
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import com.gorunjinian.metrovault.domain.service.bitcoin.MasterKey
import com.gorunjinian.metrovault.testdata.Bip39Vectors
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.PrivateKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * M4, D4: the master key is made in an array the app holds, and wiping the wallet zeroes the key
 * bitcoin-kmp works with. That rests on how bitcoin-kmp's types keep what they are given, which the
 * first test pins: should a later bitcoin-kmp copy instead, it fails here, loudly.
 */
class MasterKeyTest {

    private fun ByteArray.zeroed() = all { it == 0.toByte() }

    @Test
    fun `bitcoin-kmp's ByteVector32, ExtendedPrivateKey and PrivateKey keep the array they are given`() {
        val bytes = ByteArray(64) { (it + 1).toByte() }
        val secret = ByteVector32(bytes, 0)
        val chain = ByteVector32(bytes, 32)
        val key = DeterministicWallet.ExtendedPrivateKey(secret, chain, 0, KeyPath.empty, 0L)
        assertSame(secret, key.secretkeybytes)
        assertSame(chain, key.chaincode)
        assertSame(secret, key.privateKey.value)
        assertSame(secret, PrivateKey(secret).value)
        bytes.fill(0)
        assertTrue("ByteVector32 reads the array in place", secret.toByteArray().zeroed() && chain.toByteArray().zeroed())
        assertTrue(key.secretkeybytes.toByteArray().zeroed() && key.chaincode.toByteArray().zeroed())
        assertTrue(key.privateKey.value.toByteArray().zeroed())
        // The one-argument constructor too
        val one = ByteArray(32) { 9 }
        val v = ByteVector32(one)
        one.fill(0)
        assertTrue(v.toByteArray().zeroed())
    }

    @Test
    fun `the master key is DeterministicWallet's, for every BIP-39 vector`() {
        for (v in Bip39Vectors.english) {
            val master = MasterKey.of(v.seed)
            assertEquals(v.mnemonic, DeterministicWallet.generate(v.seed), master.key)
            assertEquals(v.mnemonic, v.xprv, master.key.encode(DeterministicWallet.xprv))
        }
    }

    @Test
    fun `wipe zeroes the key bitcoin-kmp reads, and the seed is left as it was`() {
        val seed = Bip39Vectors.english.first().seed
        val copy = seed.copyOf()
        val master = MasterKey.of(seed)
        val key = master.key
        master.wipe()
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertTrue(key.chaincode.toByteArray().zeroed())
        assertTrue(key.privateKey.value.toByteArray().zeroed())
        assertArrayEquals(copy, seed)
    }

    /** Fails before M4: WalletState.wipe() only dropped its reference to an immutable key. */
    @Test
    fun `wiping a wallet's state zeroes its master key`() {
        val keys = BitcoinService().walletFromSeed(Bip39Vectors.english.first().seed, "m/84'/0'/0'")!!
        val state = WalletState("w", "m/84'/0'/0'", keys.fingerprint, keys.master, keys.accountPublicKey)
        val key = state.getMasterPrivateKey()!!
        state.wipe()
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertTrue(key.chaincode.toByteArray().zeroed())
    }

    @Test
    fun `walletFromSeed gives what DeterministicWallet gives, and leaves the seed`() {
        val service = BitcoinService()
        for (v in Bip39Vectors.english.take(6)) {
            val seed = v.seed.copyOf()
            val got = service.walletFromSeed(seed, "m/84'/1'/0'")!!
            val master = DeterministicWallet.generate(v.seed)
            assertEquals(master.derivePrivateKey(KeyPath("m/84'/1'/0'")).extendedPublicKey, got.accountPublicKey)
            assertEquals(service.fingerprint(v.seed), got.fingerprint)
            assertArrayEquals(v.seed, seed)
            got.master.wipe()
        }
        assertNull(service.walletFromSeed(ByteArray(64), "not a path"))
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
            assertArrayEquals("keySize=$size", expected, KeyDerivation.hmacSha512(key, data))
        }
    }

    @Test
    fun `DerivedWalletKeys wipe zeroes master key and toString hides key material`() {
        val keys = BitcoinService().walletFromSeed(Bip39Vectors.english.first().seed, "m/84'/0'/0'")!!
        val secretHex = keys.masterPrivateKey.secretkeybytes.toHex()
        val chainHex = keys.masterPrivateKey.chaincode.toHex()
        assertFalse(keys.toString().contains(secretHex, ignoreCase = true))
        assertFalse(keys.toString().contains(chainHex, ignoreCase = true))
        assertFalse(keys.master.toString().contains(secretHex, ignoreCase = true))
        assertFalse(keys.master.toString().contains(chainHex, ignoreCase = true))

        val key = keys.masterPrivateKey
        keys.wipe()
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertTrue(key.chaincode.toByteArray().zeroed())
    }

    @Test
    fun `app source never formats or calls toString on an ExtendedPrivateKey`() {
        val root = File("src/main/java/com/gorunjinian/metrovault")
        assertTrue("run from app project dir: ${root.absolutePath}", root.isDirectory)
        val keyFormat = Regex("""\$\{?\s*(?:masterPrivateKey|master\.key)\b|\b(?:masterPrivateKey|master\.key)\s*\.toString\s*\(""")
        val extKeyToString = Regex("""\bExtendedPrivateKey\b[^\n]*\.toString\s*\(""")
        val hits = ArrayList<String>()
        for (file in root.walkTopDown().filter { it.isFile && it.extension == "kt" }) {
            val rel = file.relativeTo(root).invariantSeparatorsPath
            val lines = file.readLines()
            val mentionsExtKey = lines.any { it.contains("ExtendedPrivateKey") }
            lines.forEachIndexed { idx, raw ->
                val line = raw.substringBefore("//")
                if (keyFormat.containsMatchIn(line) || extKeyToString.containsMatchIn(line)) {
                    hits += "$rel:${idx + 1}: ${line.trim()}"
                }
                if (mentionsExtKey && Regex("""\$\{?\s*master\b|\bmaster\s*\.toString\s*\(""").containsMatchIn(line)) {
                    hits += "$rel:${idx + 1}: ${line.trim()}"
                }
            }
        }
        assertEquals("ExtendedPrivateKey must never be string-formatted or printed", emptyList<String>(), hits)
    }
}
