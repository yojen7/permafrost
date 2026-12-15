package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.domain.bitcoin.carried.Bip39
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.btc.MnemonicCode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.SecureRandom

/**
 * The word counts BIP-39 defines (`Bip39.VALID_WORD_COUNTS`, carried from vaultovich), and only
 * those, between entropy and words ([Bip39Seed]). Named for MnemonicService, which generated the
 * duress wallet's phrase and is gone: that wallet is now random entropy, never made into words.
 */
class MnemonicServiceWordCountTest {

    @Test
    fun everyValidWordCountGeneratesAPhraseOfThatLength() {
        assertEquals(Bip39.VALID_WORD_COUNTS.toSet(), Bip39Seed.WORD_COUNTS)
        Bip39.VALID_WORD_COUNTS.forEach { count ->
            // 32 bits of entropy per 3 words: 12 -> 16 bytes ... 24 -> 32 bytes
            val entropy = ByteArray(count * 4 / 3).also { SecureRandom().nextBytes(it) }
            val indexes = Bip39Seed.indexes(entropy)
            assertEquals(count, indexes.size)
            io.github.yojen7.permafrost.btc.LegacyMnemonicCode.validate(indexes.map { MnemonicCode.englishWordlist[it] })
            assertArrayEquals(entropy, Bip39Seed.entropy(indexes))
        }
    }

    @Test
    fun unsupportedWordCountsAreRefused() {
        listOf(0, 9, 13, 27).forEach { count ->
            assertThrows(IllegalArgumentException::class.java) {
                Bip39Seed.indexes(ByteArray(count * 4 / 3))
            }
            assertNull(Bip39Seed.entropy(IntArray(count)))
        }
    }
}
