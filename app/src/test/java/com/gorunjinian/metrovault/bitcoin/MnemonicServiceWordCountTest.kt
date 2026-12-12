package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.domain.service.bitcoin.MnemonicService
import com.gorunjinian.metrovault.domain.bitcoin.carried.Bip39
import fr.acinq.bitcoin.MnemonicCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Mnemonic generation, which only the duress wallet uses, covers exactly the word counts
 * BIP-39 defines (`Bip39.VALID_WORD_COUNTS`, carried from vaultovich).
 */
class MnemonicServiceWordCountTest {

    private val service = MnemonicService()

    @Test
    fun everyValidWordCountGeneratesAPhraseOfThatLength() {
        Bip39.VALID_WORD_COUNTS.forEach { count ->
            val words = service.generateMnemonic(count)
            assertEquals(count, words.size)
            MnemonicCode.validate(words)
        }
    }

    @Test
    fun unsupportedWordCountsAreRefused() {
        // Used to fall back to a 24-word phrase without saying so
        listOf(0, 9, 13, 27).forEach { count ->
            assertThrows(IllegalArgumentException::class.java) {
                service.generateMnemonic(count)
            }
        }
    }
}
