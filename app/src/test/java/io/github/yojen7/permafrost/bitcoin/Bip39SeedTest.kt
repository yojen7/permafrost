package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import io.github.yojen7.permafrost.btc.MnemonicCode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Random

/**
 * BIP-39 on arrays ([Bip39Seed]) against the published English vectors and against bitcoin-kmp's
 * own MnemonicCode, an independent implementation that works on Strings (kept for tests only).
 */
class Bip39SeedTest {

    private val list = MnemonicCode.englishWordlist

    private fun indexesOf(words: List<String>) = IntArray(words.size) { list.indexOf(words[it]) }

    private fun wordsOf(indexes: IntArray) = indexes.map { list[it] }

    // ---- the published vectors ---------------------------------------------------------------------

    @Test
    fun `the vectors' entropy gives their words, and their words their entropy`() {
        assertEquals(24, Bip39Vectors.english.size)
        for (v in Bip39Vectors.english) {
            assertEquals(v.mnemonic, v.words, wordsOf(Bip39Seed.indexes(v.entropy)))
            assertArrayEquals(v.mnemonic, v.entropy, Bip39Seed.entropy(indexesOf(v.words)))
        }
    }

    @Test
    fun `the vectors' seeds with the passphrase TREZOR`() {
        for (v in Bip39Vectors.english) {
            assertArrayEquals(v.mnemonic, v.seed, Bip39Seed.seed(v.entropy, Bip39Vectors.PASSPHRASE.toCharArray()))
        }
    }

    // ---- round trips -----------------------------------------------------------------------------

    @Test
    fun `entropy to words and back, for every size, as MnemonicCode has it`() {
        assertEquals(setOf(12, 15, 18, 21, 24), Bip39Seed.WORD_COUNTS)
        val random = Random(39)
        for (size in listOf(16, 20, 24, 28, 32)) repeat(200) {
            val entropy = ByteArray(size).also(random::nextBytes)
            val indexes = Bip39Seed.indexes(entropy)
            assertEquals(size * 3 / 4, indexes.size)
            assertEquals(io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toMnemonics(entropy), wordsOf(indexes))
            assertArrayEquals(entropy, Bip39Seed.entropy(indexes))
        }
    }

    @Test
    fun `the seed is MnemonicCode's, with and without a passphrase`() {
        val random = Random(2048)
        repeat(200) { i ->
            val entropy = ByteArray(if (i % 2 == 0) 16 else 32).also(random::nextBytes)
            // Printable ASCII without a space at either end, or none
            val passphrase = if (i % 5 == 0) "" else String(CharArray(1 + random.nextInt(20)) { ('!' + random.nextInt(94)) })
            assertArrayEquals(
                "case $i", io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toMnemonics(entropy), passphrase),
                Bip39Seed.seed(entropy, passphrase.toCharArray())
            )
        }
    }

    @Test
    fun `a passphrase the rules refuse derives nothing`() {
        for (bad in listOf(" lead", "trail ", "café")) {
            assertThrows(IllegalArgumentException::class.java) { Bip39Seed.seed(ByteArray(16), bad.toCharArray()) }
        }
    }

    @Test
    fun `seed and indexes leave their inputs as they were`() {
        val entropy = ByteArray(16) { 7 }
        val passphrase = "made-up".toCharArray()
        Bip39Seed.seed(entropy, passphrase)
        Bip39Seed.indexes(entropy)
        assertArrayEquals(ByteArray(16) { 7 }, entropy)
        assertArrayEquals("made-up".toCharArray(), passphrase)
    }

    @Test
    fun `sentences of 127, 128 and 129 bytes match MnemonicCode across the SHA-512 HMAC block boundary`() {
        // 18-word mnemonics have 17 spaces; 17 prefix words totaling 105 chars + 17 spaces = 122 bytes,
        // so valid last words of length 5, 6 and 7 produce exact 127-, 128- and 129-byte sentences.
        val sixLetter = list.filter { it.length == 6 }
        val basePrefix = List(3) { "abandon" } + List(13) { sixLetter[0] }
        val found = LinkedHashMap<Int, List<String>>()
        for (word17 in sixLetter) {
            val first = basePrefix + word17
            for (last in Bip39Seed.lastWords(indexesOf(first))) {
                val words = first + last
                val bytes = words.joinToString(" ").toByteArray(Charsets.US_ASCII).size
                if (bytes in 127..129 && bytes !in found) found[bytes] = words
            }
            if (found.size == 3) break
        }
        assertEquals("found 127, 128 and 129 byte sentences", setOf(127, 128, 129), found.keys)
        for ((len, words) in found) {
            val entropy = Bip39Seed.entropy(indexesOf(words))!!
            for (passphrase in listOf("", "TREZOR")) {
                assertArrayEquals(
                    "sentence=$len passphrase='$passphrase'",
                    io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(words, passphrase),
                    Bip39Seed.seed(entropy, passphrase.toCharArray()),
                )
            }
        }
    }

    // ---- refusals --------------------------------------------------------------------------------

    @Test
    fun `a wrong checksum is refused, every wrong last word of every 12 and 24 word vector`() {
        for (v in Bip39Vectors.english.filter { it.words.size == 12 || it.words.size == 24 }) {
            val first = indexesOf(v.words.dropLast(1))
            val valid = Bip39Seed.lastWords(first).toSet()
            for ((i, w) in list.withIndex()) {
                val got = Bip39Seed.entropy(first + i)
                if (w in valid) assertNotNull("${v.mnemonic} / $w", got) else assertNull("${v.mnemonic} / $w", got)
            }
        }
    }

    @Test
    fun `counts BIP-39 doesn't allow and indexes outside the list are refused`() {
        val twelve = indexesOf(Bip39Vectors.english.first().words)
        assertNull(Bip39Seed.entropy(twelve.copyOf(11)))
        assertNull(Bip39Seed.entropy(twelve + 0))
        for (count in listOf(0, 9, 25, 27)) assertNull(Bip39Seed.entropy(IntArray(count)))
        assertNull(Bip39Seed.entropy(twelve.copyOf().also { it[3] = 2048 }))
        assertNull(Bip39Seed.entropy(twelve.copyOf().also { it[3] = -1 }))
        for (size in listOf(0, 12, 15, 17, 33, 36)) {
            assertThrows(IllegalArgumentException::class.java) { Bip39Seed.indexes(ByteArray(size)) }
        }
    }

    // ---- words -----------------------------------------------------------------------------------

    @Test
    fun `indexOf finds every listed word and nothing else`() {
        for ((i, w) in list.withIndex()) assertEquals(w, i, Bip39Seed.indexOf(w.toCharArray()))
        for (w in listOf("", "a", "aban", "abandonx", "zooo", "Abandon", "About", "about ", "notaword", "yellowy", "zz")) {
            assertEquals(w, -1, Bip39Seed.indexOf(w.toCharArray()))
        }
    }

    // ---- the last word ---------------------------------------------------------------------------

    /** What Calculate last word computed before: every listed word that io.github.yojen7.permafrost.btc.LegacyMnemonicCode.validate accepts last. */
    private fun referenceLastWords(first: List<String>): List<String> =
        list.filter { runCatching { io.github.yojen7.permafrost.btc.LegacyMnemonicCode.validate(first + it, list) }.isSuccess }

    @Test
    fun `lastWords is the old brute force, 128 after 11 words and 8 after 23`() {
        val random = Random(11)
        for (count in listOf(11, 23)) repeat(25) {
            val first = List(count) { list[random.nextInt(2048)] }
            val got = Bip39Seed.lastWords(indexesOf(first))
            assertEquals(if (count == 11) 128 else 8, got.size)
            assertEquals(first.joinToString(" "), referenceLastWords(first), got)
        }
        for (count in listOf(14, 17, 20)) {
            val first = List(count) { list[random.nextInt(2048)] }
            assertEquals(referenceLastWords(first), Bip39Seed.lastWords(indexesOf(first)))
        }
        val complete = indexesOf(Bip39Vectors.english.first().words)
        for (prefix in listOf(IntArray(0), IntArray(10), complete, IntArray(10) + -1, IntArray(10) + 2048)) {
            assertEquals(emptyList<String>(), Bip39Seed.lastWords(prefix))
        }
    }

    @Test
    fun `distinctWords counts different words`() {
        assertEquals(2, Bip39Seed.distinctWords(indexesOf(Bip39Vectors.english.first().words)))
        assertEquals(12, Bip39Seed.distinctWords(IntArray(12) { it * 100 }))
        assertEquals(1, Bip39Seed.distinctWords(IntArray(24) { 5 }))
    }
}
