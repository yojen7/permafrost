package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.domain.service.bitcoin.KnownSeeds
import io.github.yojen7.permafrost.domain.service.bitcoin.KnownSeeds.Warning
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import io.github.yojen7.permafrost.testdata.TestEntropy
import io.github.yojen7.permafrost.btc.MnemonicCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.security.MessageDigest
import java.util.Random

/** The warning on a seed nobody should keep coins on ([KnownSeeds]). */
class KnownSeedsTest {

    private val list = MnemonicCode.englishWordlist

    private fun entropyOf(words: List<String>) =
        Bip39Seed.entropy(IntArray(words.size) { list.indexOf(words[it]) }) ?: error("not a valid mnemonic: $words")

    @Test
    fun `every published seed on the list is known, the BIP-39 vectors and the kit's among them`() {
        assertEquals(30, KnownSeeds.size)
        for (v in Bip39Vectors.english) assertEquals(v.mnemonic, Warning.KNOWN, KnownSeeds.warning(v.entropy))
        for (m in listOf(
            "all all all all all all all all all all all all",
            "test test test test test test test test test test test junk",
            "candy maple cake sugar pudding cream honey rich smooth crumble sweet treat",
            "myth like bonus scare over problem client lizard pioneer submit female collect",
            "girl mad pet galaxy egg matter matrix prison refuse sense ordinary nose",
            "army van defense carry jealous true garbage claim echo media make crunch",
        )) assertEquals(m, Warning.KNOWN, KnownSeeds.warning(entropyOf(m.split(" "))))
        // The KAT kit's K1 and K2
        for (id in listOf("K1", "K2")) {
            assertEquals(id, Warning.KNOWN, KnownSeeds.warning(TestEntropy.of(KatKit.wallet(id).mnemonic)))
        }
    }

    @Test
    fun `every entropy of one byte repeated warns, at 16 and 32 bytes`() {
        for (size in listOf(16, 32)) for (b in 0..255) {
            val w = KnownSeeds.warning(ByteArray(size) { b.toByte() })
            assertEquals("$b x $size", true, w != null)
        }
    }

    @Test
    fun `every 16-byte and 32-byte entropy of two bytes repeated warns`() {
        for (size in listOf(16, 32)) for (a in 0..255) for (b in 0..255) {
            val e = ByteArray(size) { (if (it % 2 == 0) a else b).toByte() }
            assertNotNull("$size: $a $b", KnownSeeds.warning(e))
        }
    }

    @Test
    fun `four-byte and eight-byte periodic entropies warn for every BIP-39 size`() {
        val random = Random(48)
        for (period in listOf(4, 8)) for (size in listOf(16, 20, 24, 28, 32)) {
            repeat(50) {
                val base = ByteArray(period).also(random::nextBytes)
                val e = ByteArray(size) { base[it % period] }
                assertNotNull("period=$period size=$size", KnownSeeds.warning(e))
            }
        }
        // Specific 4-byte and 8-byte periodic seeds with all distinct words hit Warning.PATTERN
        val p4 = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        assertEquals(Warning.PATTERN, KnownSeeds.warning(ByteArray(16) { p4[it % 4] }))
        val p8 = byteArrayOf(0x12, 0x34, 0x56, 0x78, 0x9a.toByte(), 0xbc.toByte(), 0xde.toByte(), 0xf0.toByte())
        assertEquals(Warning.PATTERN, KnownSeeds.warning(ByteArray(16) { p8[it % 8] }))
        assertEquals(Warning.PATTERN, KnownSeeds.warning(ByteArray(32) { p8[it % 8] }))
        // Flipping one byte breaks the period: no warning
        val almost = ByteArray(16) { p8[it % 8] }.also { it[15] = (it[15].toInt() xor 1).toByte() }
        assertNull(KnownSeeds.warning(almost))
    }

    @Test
    fun `arithmetic byte sequences warn as PATTERN and near-misses do not`() {
        val counting16 = ByteArray(16) { it.toByte() }
        assertEquals(Warning.PATTERN, KnownSeeds.warning(counting16))
        val counting32 = ByteArray(32) { it.toByte() }
        assertEquals(Warning.PATTERN, KnownSeeds.warning(counting32))
        val descending = ByteArray(16) { (0xFF - it).toByte() }
        assertEquals(Warning.PATTERN, KnownSeeds.warning(descending))
        val wrapAround = ByteArray(16) { (0xF8 + it).toByte() }
        assertEquals(Warning.PATTERN, KnownSeeds.warning(wrapAround))
        val stride3 = ByteArray(16) { (5 + it * 3).toByte() }
        assertEquals(Warning.PATTERN, KnownSeeds.warning(stride3))
        // Breaking the last step removes the warning
        val almostCounting = counting16.copyOf().also { it[15] = 0x10 }
        assertNull(KnownSeeds.warning(almostCounting))
    }

    @Test
    fun `non-pattern weak seeds from the review table do not warn (documented scope)`() {
        // ASCII text and SHA-256 of a common word are outside the structural rules
        assertNull(KnownSeeds.warning("password12345678".toByteArray(Charsets.US_ASCII)))
        val brainwallet = MessageDigest.getInstance("SHA-256").digest("password".toByteArray(Charsets.US_ASCII))
        assertNull(KnownSeeds.warning(brainwallet))
    }

    /** A seed of [count] words with exactly [distinct] different ones, its last word from lastWords. */
    private fun seedWith(count: Int, distinct: Int, random: Random): ByteArray {
        while (true) {
            val pool = List(distinct) { list[random.nextInt(2048)] }.distinct()
            if (pool.size < distinct) continue
            // Every pool word once, the rest repeats of the first ones; the last word is a valid one
            val first = (pool + List(count - 1 - pool.size) { pool[it % pool.size] }).take(count - 1)
            val indexes = IntArray(first.size) { list.indexOf(first[it]) }
            val last = Bip39Seed.lastWords(indexes).firstOrNull { (first + it).toSet().size == distinct } ?: continue
            return entropyOf(first + last)
        }
    }

    @Test
    fun `the boundary is at three quarters of the words`() {
        val random = Random(34)
        repeat(20) {
            assertEquals(Warning.REPEATS, KnownSeeds.warning(seedWith(12, 9, random)))
            assertNull(KnownSeeds.warning(seedWith(12, 10, random)))
            assertEquals(Warning.REPEATS, KnownSeeds.warning(seedWith(24, 18, random)))
            assertNull(KnownSeeds.warning(seedWith(24, 19, random)))
        }
    }

    @Test
    fun `random seeds don't warn`() {
        // Seeded, so it can't flake: at 2.6e-6 per 12-word seed, 0.003 expected in 1,000
        val random = Random(1000)
        for (size in listOf(16, 20, 24, 28, 32)) repeat(1000) {
            val e = ByteArray(size).also(random::nextBytes)
            assertNull(e.joinToString("") { "%02x".format(it) }, KnownSeeds.warning(e))
        }
    }

    @Test
    fun `the entropy is left as it was`() {
        val e = ByteArray(16) { (it * 17).toByte() }
        KnownSeeds.warning(e)
        assertEquals((0 until 16).map { (it * 17).toByte() }, e.toList())
    }
}
