package io.github.yojen7.permafrost.feature.wallet.create

import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.btc.MnemonicCode

/**
 * The seed words being typed on the in-app keyboard: the words taken so far, and the letters typed
 * of the next one. The import wizard and Calculate last word each hold one.
 *
 * The words are secrets, so they are kept as `CharArray`s that are zeroed as they go: a word when
 * it is removed, everything on [wipe]. The letters being typed sit in one fixed buffer, so typing
 * makes no copies. Nothing here makes a `String` of what was typed: the words go on as their
 * indexes in the wordlist ([indexes]) or as the entropy they encode ([entropy]), arrays the caller
 * zeroes.
 *
 * @param expected how many words are wanted
 * @param onChange called after every change, on the caller's thread
 */
class SeedWords(expected: Int, private val onChange: () -> Unit = {}) {

    private val taken = ArrayList<CharArray>()

    /** The words taken so far, in order. The arrays are this object's own: read, never keep. */
    val words: List<CharArray> get() = taken

    /** The letters typed of the next word: the first [typedLength] of [typed]. */
    val typed = CharArray(MAX_WORD_LENGTH)
    var typedLength = 0
        private set

    /** How many words are wanted. Shrinking drops words past the new count and clears any typed letters. */
    var expected: Int = expected
        set(value) {
            val shrank = value < field
            field = value
            while (taken.size > value) taken.removeAt(taken.lastIndex).fill(NUL)
            if (shrank) clearTyped()
            onChange()
        }

    val isComplete: Boolean get() = taken.size == expected

    /** The first wordlist words, at most [MAX_SUGGESTIONS], that start with the letters typed. */
    fun suggestions(): List<String> {
        val found = ArrayList<String>(MAX_SUGGESTIONS)
        if (typedLength == 0) return found
        for (word in MnemonicCode.englishWordlist) {
            if (word.length >= typedLength && (0 until typedLength).all { word[it] == typed[it] }) {
                found += word
                if (found.size == MAX_SUGGESTIONS) break
            }
        }
        return found
    }

    /** A letter key. Nothing is taken once the words are complete, or past the longest word. */
    fun type(letter: Char) {
        if (isComplete || typedLength == typed.size) return
        typed[typedLength++] = letter.lowercaseChar()
        onChange()
    }

    /** Drops the last letter typed; with none typed, takes the last word back to be edited. */
    fun backspace() {
        if (typedLength > 0) {
            typed[--typedLength] = NUL
        } else if (taken.isNotEmpty()) {
            val last = taken.removeAt(taken.lastIndex)
            last.copyInto(typed, endIndex = minOf(last.size, typed.size))
            typedLength = minOf(last.size, typed.size)
            last.fill(NUL)
        } else {
            return
        }
        onChange()
    }

    /** Takes [word] (a suggestion, so a wordlist word) as the next word, in place of the letters typed. */
    fun add(word: String) {
        if (isComplete) return
        taken += word.toCharArray()
        clearTyped()
        onChange()
    }

    /** Removes the word at [index]; the words after it move up. */
    fun remove(index: Int) {
        if (index !in taken.indices) return
        taken.removeAt(index).fill(NUL)
        onChange()
    }

    /** Zeroes and drops every word and the letters typed. */
    fun wipe() {
        taken.forEach { it.fill(NUL) }
        taken.clear()
        clearTyped()
        onChange()
    }

    /**
     * The words' indexes in the English wordlist, in a new array the caller zeroes; -1 for a word
     * not on the list (none can be typed here).
     */
    fun indexes(): IntArray = IntArray(taken.size) { Bip39Seed.indexOf(taken[it]) }

    /**
     * The entropy the words encode, in a new array the caller zeroes; null until they are all in,
     * and for words that are not a valid seed (a word not on the list, a wrong checksum).
     */
    fun entropy(): ByteArray? {
        if (!isComplete) return null
        val indexes = indexes()
        return try {
            Bip39Seed.entropy(indexes)
        } finally {
            indexes.fill(0)
        }
    }

    private fun clearTyped() {
        typed.fill(NUL)
        typedLength = 0
    }

    companion object {
        /** The longest word of the English BIP-39 wordlist. */
        const val MAX_WORD_LENGTH = 8

        /** How many suggestions the keyboard offers at most. */
        const val MAX_SUGGESTIONS = 8

        private const val NUL = '\u0000'
    }
}
