package io.github.yojen7.permafrost.domain.service.bitcoin

import io.github.yojen7.permafrost.core.crypto.KeyDerivation
import io.github.yojen7.permafrost.btc.MnemonicCode
import java.security.MessageDigest

/**
 * BIP-39 on arrays: words to entropy and back, and the seed, with no `String` made of a secret.
 *
 * Words are handled as their indexes in the English word list (11 bits each); the entropy, the
 * indexes and the sentence are arrays. Every array a function returns is new and the caller zeroes
 * it; every array made on the way is zeroed before the function returns. The only `String`s are
 * the word list's own, which are public: a word's characters are read from it, never copied into a
 * new `String`.
 *
 * The seed is BIP-39's PBKDF2-HMAC-SHA512 of the sentence (the words joined by single spaces) with
 * the salt "mnemonic" and the passphrase, 2048 rounds ([KeyDerivation.pbkdf2Hmac]). Permafrost takes
 * English words and printable-ASCII passphrases only ([SeedTextRules]), for which BIP-39's NFKD
 * changes nothing, so the bytes are the characters.
 */
object Bip39Seed {

    /** Mnemonic lengths BIP-39 allows: 12 to 24 words, in steps of 3. */
    val WORD_COUNTS: Set<Int> = setOf(12, 15, 18, 21, 24)

    private const val LIST_SIZE = 2048
    private const val BITS = 11
    private val MNEMONIC = byteArrayOf('m'.code.toByte(), 'n'.code.toByte(), 'e'.code.toByte(), 'm'.code.toByte(),
        'o'.code.toByte(), 'n'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte())

    private val list: List<String> get() = MnemonicCode.englishWordlist

    /**
     * The index of the first [length] characters of [word] in the English list, or -1 when they are
     * not a listed word. A binary search that compares characters: no `String` is made.
     */
    fun indexOf(word: CharArray, length: Int = word.size): Int {
        var low = 0
        var high = LIST_SIZE - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val listed = list[mid]
            var c = 0
            var i = 0
            while (c == 0 && i < minOf(listed.length, length)) {
                c = listed[i] - word[i]
                i++
            }
            if (c == 0) c = listed.length - length
            when {
                c < 0 -> low = mid + 1
                c > 0 -> high = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    /**
     * The entropy that [indexes] encode, in a new array; null for a count BIP-39 doesn't allow, an
     * index outside the list, or a checksum that doesn't match.
     */
    fun entropy(indexes: IntArray): ByteArray? {
        val n = indexes.size
        if (n !in WORD_COUNTS || indexes.any { it !in 0 until LIST_SIZE }) return null
        val checksumBits = n / 3
        val size = (n * BITS - checksumBits) / 8
        val all = ByteArray(size + 1)
        val hash = ByteArray(32)
        try {
            for (k in 0 until n) putBits(all, k * BITS, indexes[k], BITS)
            val entropy = all.copyOf(size)
            sha256(entropy, hash)
            val given = (all[size].toInt() and 0xFF) ushr (8 - checksumBits)
            val wanted = (hash[0].toInt() and 0xFF) ushr (8 - checksumBits)
            if (given == wanted) return entropy
            entropy.fill(0)
            return null
        } finally {
            all.fill(0)
            hash.fill(0)
        }
    }

    /** The word indexes of [entropy] (16 to 32 bytes, in steps of 4), its checksum word last. */
    fun indexes(entropy: ByteArray): IntArray {
        require(entropy.size in 16..32 && entropy.size % 4 == 0) { "invalid entropy size ${entropy.size}" }
        val all = entropy.copyOf(entropy.size + 1)
        val hash = ByteArray(32)
        try {
            sha256(entropy, hash)
            all[entropy.size] = hash[0]
            val n = (entropy.size * 8 + entropy.size / 4) / BITS
            return IntArray(n) { getBits(all, it * BITS, BITS) }
        } finally {
            all.fill(0)
            hash.fill(0)
        }
    }

    /**
     * The BIP-39 seed (64 bytes) of [entropy] with [passphrase], empty for none. Throws
     * IllegalArgumentException, deriving nothing, for a passphrase [SeedTextRules] refuses.
     * [entropy] and [passphrase] are only read.
     */
    fun seed(entropy: ByteArray, passphrase: CharArray): ByteArray {
        SeedTextRules.passphraseProblem(passphrase)?.let { throw IllegalArgumentException(it) }
        val indexes = indexes(entropy)
        val sentence = sentence(indexes)
        val salt = MNEMONIC.copyOf(MNEMONIC.size + passphrase.size)
        try {
            for (i in passphrase.indices) salt[MNEMONIC.size + i] = passphrase[i].code.toByte()
            return KeyDerivation.pbkdf2Hmac("SHA-512", sentence, salt, 2048)
        } finally {
            indexes.fill(0)
            sentence.fill(0)
            salt.fill(0)
        }
    }

    /** The words of [indexes] joined by single spaces, as ASCII bytes, in a new array. */
    private fun sentence(indexes: IntArray): ByteArray {
        var size = indexes.size - 1
        for (i in indexes) size += list[i].length
        val out = ByteArray(size)
        var o = 0
        for ((k, i) in indexes.withIndex()) {
            if (k > 0) out[o++] = ' '.code.toByte()
            val word = list[i]
            for (c in word.indices) out[o++] = word[c].code.toByte()
        }
        return out
    }

    /**
     * Every word that completes [first] (11, 14, 17, 20 or 23 word indexes) into a mnemonic with a
     * valid checksum: the list's own `String`s, in list order. 128 of them after 11 words, 8 after
     * 23. Empty for another count or an index outside the list.
     *
     * The last word holds the entropy's last free bits and the checksum, so each value of the free
     * bits gives exactly one word: one SHA-256 each, over one entropy array, zeroed at the end.
     */
    fun lastWords(first: IntArray): List<String> {
        val n = first.size + 1
        if (n !in WORD_COUNTS || first.any { it !in 0 until LIST_SIZE }) return emptyList()
        val checksumBits = n / 3
        val free = BITS - checksumBits
        val entropy = ByteArray((n * BITS - checksumBits) / 8)
        val hash = ByteArray(32)
        val md = MessageDigest.getInstance("SHA-256")
        try {
            for (k in first.indices) putBits(entropy, k * BITS, first[k], BITS)
            val out = ArrayList<String>(1 shl free)
            for (f in 0 until (1 shl free)) {
                putBits(entropy, first.size * BITS, f, free)
                md.update(entropy)
                md.digest(hash, 0, 32)
                out += list[(f shl checksumBits) or ((hash[0].toInt() and 0xFF) ushr (8 - checksumBits))]
            }
            return out
        } finally {
            entropy.fill(0)
            hash.fill(0)
            md.reset()
        }
    }

    /** How many different words [indexes] holds. */
    fun distinctWords(indexes: IntArray): Int {
        val seen = BooleanArray(LIST_SIZE)
        var count = 0
        for (i in indexes) if (!seen[i]) {
            seen[i] = true
            count++
        }
        seen.fill(false)
        return count
    }

    private fun sha256(data: ByteArray, out: ByteArray) {
        val md = MessageDigest.getInstance("SHA-256")
        try {
            md.update(data)
            md.digest(out, 0, 32)
        } finally {
            md.reset()
        }
    }

    /** Writes the low [width] bits of [value] into [buf] from bit [offset] on, most significant first. */
    private fun putBits(buf: ByteArray, offset: Int, value: Int, width: Int) {
        for (b in 0 until width) {
            val at = offset + b
            val mask = 0x80 ushr (at % 8)
            val bit = (value ushr (width - 1 - b)) and 1
            buf[at / 8] = (if (bit == 1) buf[at / 8].toInt() or mask else buf[at / 8].toInt() and mask.inv()).toByte()
        }
    }

    private fun getBits(buf: ByteArray, offset: Int, width: Int): Int {
        var v = 0
        for (b in 0 until width) {
            val at = offset + b
            v = (v shl 1) or ((buf[at / 8].toInt() ushr (7 - at % 8)) and 1)
        }
        return v
    }
}
