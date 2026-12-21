package io.github.yojen7.permafrost.feature.wallet.create

import io.github.yojen7.permafrost.btc.MnemonicCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The seed words as the in-app keyboard types them: what is offered, taken, taken back and wiped. */
class SeedWordsTest {

    private var changes = 0
    private val seed = SeedWords(12) { changes++ }

    private fun type(letters: String) = letters.forEach(seed::type)
    private fun typed() = String(seed.typed, 0, seed.typedLength)
    private fun words() = seed.words.map { String(it) }
    private fun CharArray.zeroed() = all { it == '\u0000' }

    @Test
    fun `the letters typed are offered as the first wordlist words that start with them`() {
        assertEquals(emptyList<String>(), seed.suggestions())

        type("ab")
        assertEquals(listOf("abandon", "ability", "able", "about", "above", "absent", "absorb", "abstract"), seed.suggestions())

        type("o")
        assertEquals(listOf("about", "above"), seed.suggestions())

        type("z")
        assertEquals("aboz", typed())
        assertEquals(emptyList<String>(), seed.suggestions())
    }

    @Test
    fun `a word typed in full is the first one offered, also when longer words start with it`() {
        for (word in listOf("act", "bar", "about", "abandon", "zoo")) {
            type(word)
            assertEquals(word, seed.suggestions().first())
            seed.add(seed.suggestions().first())
        }
        assertEquals(listOf("act", "bar", "about", "abandon", "zoo"), words())
    }

    @Test
    fun `a key in upper case types the same letter, and nothing is typed past the longest word`() {
        type("AB")
        assertEquals("ab", typed())
        type("cdefghij")
        assertEquals("abcdefgh", typed())
        assertEquals(SeedWords.MAX_WORD_LENGTH, MnemonicCode.englishWordlist.maxOf { it.length })
    }

    @Test
    fun `taking a word empties the letters typed`() {
        type("abo")
        seed.add("about")
        assertEquals(listOf("about"), words())
        assertEquals(0, seed.typedLength)
        assertTrue(seed.typed.zeroed())
    }

    @Test
    fun `backspace drops a letter, and with none typed takes the last word back to be edited`() {
        seed.add("abandon")
        seed.add("about")
        val about = seed.words[1]
        type("zo")

        seed.backspace()
        assertEquals("z", typed())
        seed.backspace()
        assertEquals("", typed())
        seed.backspace()

        assertEquals(listOf("abandon"), words())
        assertEquals("about", typed())
        assertTrue("the word's own array is zeroed", about.zeroed())
        seed.backspace()
        assertEquals("abou", typed())
        assertEquals('\u0000', seed.typed[4])
    }

    @Test
    fun `backspace with nothing typed and no word changes nothing`() {
        seed.backspace()
        assertEquals(0, changes)
    }

    @Test
    fun `once the words are complete no letter and no word is taken`() {
        repeat(12) { seed.add("abandon") }
        assertTrue(seed.isComplete)

        type("a")
        seed.add("about")

        assertEquals(0, seed.typedLength)
        assertEquals(12, seed.words.size)
    }

    @Test
    fun `a word is corrected from the end, so the words keep their order`() {
        // The paper's third word typed wrong: the words after it come back off, then all go in again
        listOf("abandon", "ability", "zoo", "able", "about").forEach(seed::add)
        repeat(3) { while (seed.typedLength > 0) seed.backspace(); seed.backspace() }
        assertEquals(listOf("abandon", "ability"), words())
        listOf("absent", "able", "about").forEach(seed::add)
        assertEquals(listOf("abandon", "ability", "absent", "able", "about"), words())
    }

    @Test
    fun `a smaller number of words drops and zeroes the words past it`() {
        val seed = SeedWords(23)
        repeat(15) { seed.add("abandon") }
        val held = seed.words.toList()

        seed.expected = 11

        assertEquals(11, seed.words.size)
        assertTrue(seed.isComplete)
        assertTrue(held.drop(11).all { it.zeroed() })
        assertFalse(held.take(11).any { it.zeroed() })
    }

    @Test
    fun `shrinking expected clears typed letters and suggestions without resurrecting them`() {
        val seed = SeedWords(24)
        repeat(12) { seed.add("abandon") }
        "aban".forEach(seed::type)
        assertEquals(listOf("abandon"), seed.suggestions())

        seed.expected = 12

        assertTrue(seed.isComplete)
        assertEquals(0, seed.typedLength)
        assertTrue(seed.typed.zeroed())
        assertEquals(emptyList<String>(), seed.suggestions())

        // Growing expected back does not bring the cleared letters back
        seed.expected = 24
        assertEquals(0, seed.typedLength)
        assertTrue(seed.typed.zeroed())
        assertEquals(emptyList<String>(), seed.suggestions())

        // Shrinking below the current expected even when words remain incomplete also clears typed
        "abo".forEach(seed::type)
        assertEquals(listOf("about", "above"), seed.suggestions())
        seed.expected = 18
        assertFalse(seed.isComplete)
        assertEquals(0, seed.typedLength)
        assertTrue(seed.typed.zeroed())
        assertEquals(emptyList<String>(), seed.suggestions())

        // Growing expected keeps letters currently being typed
        "ab".forEach(seed::type)
        seed.expected = 24
        assertEquals(2, seed.typedLength)
        assertEquals("ab", String(seed.typed, 0, seed.typedLength))
        assertTrue(seed.suggestions().isNotEmpty())
    }

    @Test
    fun `a wipe zeroes every word and the letters typed`() {
        listOf("abandon", "about").forEach(seed::add)
        type("zo")
        val held = seed.words.toList()

        seed.wipe()

        assertTrue(held.all { it.zeroed() })
        assertTrue(seed.words.isEmpty())
        assertTrue(seed.typed.zeroed())
        assertEquals(0, seed.typedLength)
    }

    @Test
    fun `the words are handed out as the wordlist's own strings, never as copies`() {
        // Handed out as their indexes in the list, whose own Strings are the only ones there are
        val list = MnemonicCode.englishWordlist
        val seed = SeedWords(list.size)
        list.forEach(seed::add)

        val indexes = seed.indexes()

        assertEquals(list.size, indexes.size)
        list.indices.forEach { assertSame(list[it], list[indexes[it]]) }
    }

    @Test
    fun `the words give the entropy they encode, once they are all in and valid`() {
        for (v in io.github.yojen7.permafrost.testdata.Bip39Vectors.english) {
            val seed = SeedWords(v.words.size)
            v.words.dropLast(1).forEach(seed::add)
            assertEquals(null, seed.entropy())
            seed.add(v.words.last())
            org.junit.Assert.assertArrayEquals(v.mnemonic, v.entropy, seed.entropy())
        }
        val bad = SeedWords(12)
        repeat(12) { bad.add("abandon") }
        assertEquals("a wrong checksum", null, bad.entropy())
    }

    @Test
    fun `every change is reported`() {
        type("ab")
        seed.add("about")
        seed.add("abandon")
        seed.backspace()
        seed.wipe()
        seed.expected = 24
        assertEquals(7, changes)
    }
}
