package io.github.yojen7.permafrost.feature.wallet.create

import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.btc.MnemonicCode

/**
 * The seed words being typed on the in-app keyboard: the words taken so far, and the letters typed
 * of the next one, or of another for a word there is ([goTo]). The import wizard, the paper check and
 * Calculate last word each hold one.
 *
 * No word ever moves: one is taken back only from the end ([backspace]), and another for one before
 * that goes into the same place. A word removed from the middle and typed again would land at the
 * end, and a reordered seed can still pass the checksum.
 *
 * The words are secrets, so they are kept as `CharArray`s that are zeroed as they go: a word when
 * backspace takes it back or another takes its place, everything on [wipe]. The letters being typed
 * sit in one fixed buffer, so typing makes no copies. Nothing here makes a `String` of what was
 * typed: the words go on as their indexes in the wordlist ([indexes]) or as the entropy they encode
 * ([entropy]), arrays the caller zeroes.
 *
 * @param expected how many words are wanted
 * @param onChange called after every change, on the caller's thread
 */
class SeedWords(expected: Int, private val onChange: () -> Unit = {}) {

    private val taken = ArrayList<CharArray>()

    /** The words taken so far, in order. The arrays are this object's own: read, never keep. */
    val words: List<CharArray> get() = taken

    /**
     * The place, counted from 0, of the word that another is being typed for; null while letters go
     * to the next word. The old word stays in [words] until the new one is taken, but no answer is
     * given for the words meanwhile: [isComplete], [indexes] and [entropy].
     */
    var changing: Int? = null
        private set

    /** The letters typed of the word at hand: the first [typedLength] of [typed]. */
    val typed = CharArray(MAX_WORD_LENGTH)
    var typedLength = 0
        private set

    /**
     * How many words are wanted. Shrinking drops words past the new count and any letters typed, and
     * a word that was being changed is no longer.
     */
    var expected: Int = expected
        set(value) {
            val shrank = value < field
            field = value
            while (taken.size > value) taken.removeAt(taken.lastIndex).fill(NUL)
            if (shrank) {
                changing = null
                clearTyped()
            }
            onChange()
        }

    val isComplete: Boolean get() = changing == null && taken.size == expected

    /**
     * The first wordlist words, at most [MAX_SUGGESTIONS], that start with the letters typed. A word
     * typed in full comes first: the list is in alphabetical order.
     */
    fun suggestions(): List<String> = if (typedLength == 0) emptyList() else matching().take(MAX_SUGGESTIONS).toList()

    /** The letters that a word of the list has after those typed. */
    fun nextLetters(): Set<Char> = matching().filter { it.length > typedLength }.mapTo(HashSet()) { it[typedLength] }

    private fun matching() = MnemonicCode.englishWordlist.asSequence()
        .filter { word -> word.length >= typedLength && (0 until typedLength).all { word[it] == typed[it] } }

    /**
     * A letter key. A letter that leads to no word is not taken, so there is always a suggestion for
     * what is typed; nor is any once the words are complete.
     */
    fun type(letter: Char) {
        val next = letter.lowercaseChar()
        if (isComplete || next !in nextLetters()) return
        typed[typedLength++] = next
        onChange()
    }

    /**
     * Drops the last letter typed; with none typed, takes the last word back to be edited, or leaves
     * a word being changed as it is.
     */
    fun backspace() {
        if (typedLength > 0) {
            typed[--typedLength] = NUL
        } else if (changing == null && taken.isNotEmpty()) {
            val last = taken.removeAt(taken.lastIndex)
            last.copyInto(typed, endIndex = minOf(last.size, typed.size))
            typedLength = minOf(last.size, typed.size)
            last.fill(NUL)
        } else {
            return
        }
        onChange()
    }

    /**
     * Goes to the word at [place], counted from 0, to type another in its place, or to the place
     * after the last word, where the next one goes: a word that was being changed is kept then. The
     * letters typed so far are dropped.
     */
    fun goTo(place: Int) {
        if (place !in 0..taken.size) return
        changing = place.takeIf { it < taken.size }
        clearTyped()
        onChange()
    }

    /**
     * Takes [word] (a suggestion, so a wordlist word) for the letters typed: in place of the word
     * being changed, whose letters are zeroed, or as the next word.
     */
    fun add(word: String) {
        if (isComplete) return
        val letters = word.toCharArray()
        val at = changing
        if (at == null) taken += letters else taken.set(at, letters).fill(NUL)
        changing = null
        clearTyped()
        onChange()
    }

    /** Zeroes and drops every word and the letters typed. */
    fun wipe() {
        taken.forEach { it.fill(NUL) }
        taken.clear()
        changing = null
        clearTyped()
        onChange()
    }

    /**
     * The words' indexes in the English wordlist, in a new array the caller zeroes; -1 for a word
     * not on the list (none can be typed here). Empty while a word is being changed.
     */
    fun indexes(): IntArray = IntArray(if (changing == null) taken.size else 0) { Bip39Seed.indexOf(taken[it]) }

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
        const val MAX_SUGGESTIONS = 3

        private const val NUL = '\u0000'
    }
}
