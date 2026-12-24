package io.github.yojen7.permafrost.feature.wallet.create

import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import org.junit.Assert.assertArrayEquals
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
        assertEquals(listOf("abandon", "ability", "able"), seed.suggestions())

        type("o")
        assertEquals(listOf("about", "above"), seed.suggestions())
    }

    @Test
    fun `each word of the list can be typed, and is the first one offered from its fourth letter on, or its last`() {
        assertEquals(2048, MnemonicCode.englishWordlist.size)
        for (word in MnemonicCode.englishWordlist) {
            word.forEachIndexed { i, letter ->
                assertTrue("$word: $letter after $i letters", letter in seed.nextLetters())
                seed.type(letter)
                assertEquals(word.take(i + 1), typed())
                if (i >= 3 || i == word.lastIndex) assertEquals(word, seed.suggestions().first())
            }
            // Also one that longer words begin with, such as "act": "action" is offered after it
            seed.add(seed.suggestions().first())
            assertEquals(listOf(word), words())
            seed.wipe()
        }
    }

    @Test
    fun `after any letters, a letter is taken when a word goes on with it, and no other`() {
        val list = MnemonicCode.englishWordlist
        for (start in list.flatMap { word -> (0..word.length).map(word::take) }.toSet()) {
            val next = list.filter { it.startsWith(start) && it != start }.map { it[start.length] }.toSet()
            type(start)
            assertEquals(start, next, seed.nextLetters())
            for (letter in ('a'..'z') - next) seed.type(letter)
            assertEquals(start, typed())
            assertTrue(start, start.isEmpty() || seed.suggestions().isNotEmpty())
            seed.wipe()
        }
        assertEquals("nothing typed: only x starts no word", ('a'..'z').toSet() - 'x', seed.nextLetters())
    }

    @Test
    fun `a key in upper case types the same letter, and the longest word fits`() {
        type("ABSTRACT")
        assertEquals("abstract", typed())
        type("s")
        assertEquals("abstract", typed())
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
    fun `backspace takes words back only from the end, so the words keep their order`() {
        listOf("abandon", "ability", "zoo", "able", "about").forEach(seed::add)
        repeat(3) { while (seed.typedLength > 0) seed.backspace(); seed.backspace() }
        assertEquals(listOf("abandon", "ability"), words())
        listOf("absent", "able", "about").forEach(seed::add)
        assertEquals(listOf("abandon", "ability", "absent", "able", "about"), words())
    }

    // ---- changing a word in its place -----------------------------------------------------------

    // A published test vector (7f x 16): no two neighbours are the same word, so a wrong place shows
    private val vector = Bip39Vectors.english.first { it.words.size == 12 && it.words[0] == "legal" }

    private fun taken(vector: Bip39Vectors.Vector = this.vector, onChange: () -> Unit = {}) =
        SeedWords(vector.words.size, onChange).also { vector.words.forEach(it::add) }

    private fun SeedWords.asStrings() = words.map { String(it) }

    @Test
    fun `the first, a middle and the last word are each replaced in place, the old one zeroed`() {
        for (place in listOf(0, 5, 11)) {
            val seed = taken()
            val before = seed.words.toList()
            seed.goTo(place)
            assertEquals(place, seed.changing)
            "zoo".forEach(seed::type)
            seed.add(seed.suggestions().first())

            assertEquals(vector.words.toMutableList().also { it[place] = "zoo" }, seed.asStrings())
            assertTrue("the old word's array", before[place].zeroed())
            for (other in before.indices - place) assertSame("word $other is not touched", before[other], seed.words[other])
            assertEquals(null, seed.changing)
            assertTrue(seed.typed.zeroed())

            // The right word again, over the wrong one: the seed is what it was
            seed.goTo(place)
            seed.add(vector.words[place])
            assertArrayEquals(vector.entropy, seed.entropy())
        }
    }

    @Test
    fun `while a word is being changed nothing is answered for the old words, until it is taken or kept`() {
        val seed = taken()
        val before = seed.words.toList()
        for (place in 0..11) {
            seed.goTo(place)
            for (typing in listOf("", "z", "zo", "zoo")) {
                while (seed.typedLength < typing.length) seed.type(typing[seed.typedLength])
                assertFalse(seed.isComplete)
                assertEquals(null, seed.entropy())
                assertEquals(0, seed.indexes().size)
            }
            // Kept
            seed.goTo(seed.words.size)
            assertTrue(seed.isComplete)
            assertArrayEquals(vector.entropy, seed.entropy())
            assertEquals(12, seed.indexes().size)
        }
        before.indices.forEach { assertSame(before[it], seed.words[it]) }
    }

    @Test
    fun `going to another word drops the letters typed, and only the last one gone to is replaced`() {
        val seed = taken()
        seed.goTo(2)
        "zo".forEach(seed::type)
        seed.goTo(7)
        assertEquals(7, seed.changing)
        assertEquals(0, seed.typedLength)
        assertTrue(seed.typed.zeroed())

        seed.add("zoo")
        assertEquals(vector.words.toMutableList().also { it[7] = "zoo" }, seed.asStrings())
    }

    @Test
    fun `a word changed partway drops the letters of the next one, which then goes on at the end`() {
        listOf("abandon", "ability", "able").forEach(seed::add)
        type("ab")
        seed.goTo(1)
        assertEquals("", typed())
        seed.add("zoo")
        assertEquals(listOf("abandon", "zoo", "able"), words())
        type("abo")
        seed.add("about")
        assertEquals(listOf("abandon", "zoo", "able", "about"), words())

        // Kept, it goes on at the end as well; no place but a word's or the next one's can be gone to
        seed.goTo(0)
        seed.goTo(4)
        assertEquals(null, seed.changing)
        val before = changes
        seed.goTo(5)
        seed.goTo(-1)
        assertEquals(before, changes)
        seed.add("above")
        assertEquals(listOf("abandon", "zoo", "able", "about", "above"), words())
    }

    @Test
    fun `backspace while a word is changed drops the letters typed, then leaves the words alone`() {
        val seed = taken()
        val before = seed.words.toList()
        seed.goTo(11)
        "zo".forEach(seed::type)
        repeat(5) { seed.backspace() }
        assertEquals(11, seed.changing)
        assertEquals(0, seed.typedLength)
        before.indices.forEach { assertSame(before[it], seed.words[it]) }
        assertEquals(vector.words, seed.asStrings())
    }

    @Test
    fun `fewer words wanted ends a change, of a word that goes and of one that stays`() {
        val long = Bip39Vectors.english.first { it.words.size == 24 && it.words[0] == "legal" }
        for (place in listOf(2, 11, 12, 17, 23)) {
            val seed = taken(long)
            val held = seed.words.toList()
            seed.goTo(place)
            "zo".forEach(seed::type)

            seed.expected = 12

            assertEquals(null, seed.changing)
            assertEquals(0, seed.typedLength)
            assertTrue(seed.typed.zeroed())
            assertEquals(long.words.take(12), seed.asStrings())
            assertTrue(seed.isComplete)
            assertTrue(held.drop(12).all { it.zeroed() })
            // Nothing is left of the change once there is room again
            seed.expected = 24
            seed.add("zoo")
            assertEquals(long.words.take(12) + "zoo", seed.asStrings())
        }
        // More words wanted: the change goes on
        val seed = taken()
        seed.goTo(3)
        seed.type('z')
        seed.expected = 24
        assertEquals(3, seed.changing)
        assertEquals(1, seed.typedLength)
    }

    @Test
    fun `clear all while a word is changed zeroes everything, and the next word is the first`() {
        val seed = taken()
        val held = seed.words.toList()
        seed.goTo(6)
        "zo".forEach(seed::type)
        seed.wipe()
        assertTrue(held.all { it.zeroed() })
        assertTrue(seed.typed.zeroed())
        assertEquals(null, seed.changing)
        seed.add("zoo")
        assertEquals(listOf("zoo"), seed.asStrings())
    }

    @Test
    fun `whatever is tapped in whatever order, the words are those a plain list would hold`() {
        val random = java.util.Random(1)
        val list = MnemonicCode.englishWordlist
        repeat(300) {
            val seed = SeedWords(12)
            val words = ArrayList<String>()
            var expected = 12
            var changing: Int? = null
            val dropped = ArrayList<CharArray>()
            repeat(120) {
                val held = seed.words.toList()
                when (random.nextInt(12)) {
                    in 0..5 -> list[random.nextInt(list.size)].let { word ->
                        seed.add(word)
                        val at = changing
                        if (at != null) words[at] = word else if (words.size < expected) words += word
                        changing = null
                    }
                    in 6..8 -> random.nextInt(expected + 1).let { place ->
                        seed.goTo(place)
                        if (place <= words.size) changing = place.takeIf { it < words.size }
                    }
                    9 -> seed.type('a' + random.nextInt(26))
                    10 -> {
                        val letters = seed.typedLength
                        seed.backspace()
                        if (letters == 0 && changing == null) words.removeLastOrNull()
                    }
                    else -> if (random.nextInt(4) == 0) {
                        seed.wipe()
                        words.clear()
                        changing = null
                    } else {
                        val fewer = expected == 24
                        expected = 36 - expected
                        seed.expected = expected
                        if (fewer) {
                            while (words.size > expected) words.removeAt(words.lastIndex)
                            changing = null
                        }
                    }
                }
                dropped += held.filter { old -> seed.words.none { it === old } }
                assertEquals(words, seed.asStrings())
                assertEquals(changing, seed.changing)
                assertEquals(changing == null && words.size == expected, seed.isComplete)
                assertEquals(if (changing == null) words.map(list::indexOf) else emptyList<Int>(), seed.indexes().toList())
            }
            assertTrue("every array that is no longer a word is zeroed", dropped.all { it.zeroed() })
        }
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
        for (v in Bip39Vectors.english) {
            val seed = SeedWords(v.words.size)
            v.words.dropLast(1).forEach(seed::add)
            assertEquals(null, seed.entropy())
            seed.add(v.words.last())
            assertArrayEquals(v.mnemonic, v.entropy, seed.entropy())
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
        seed.goTo(0)
        seed.wipe()
        seed.expected = 24
        assertEquals(8, changes)
    }
}
