package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.SeedTextRules
import io.github.yojen7.permafrost.feature.wallet.create.SeedWords
import io.github.yojen7.permafrost.feature.wallet.create.validateBip39Passphrase
import io.github.yojen7.permafrost.btc.MnemonicCode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Permafrost's seed text rules: English BIP-39 words only, and a passphrase of printable ASCII
 * with no space at either end.
 */
class SeedTextRulesTest {

    private val words12 = List(11) { "abandon" } + "about"

    /** The words' entropy as the import takes them, through [SeedWords]; null when they are no seed. */
    private fun entropy(words: List<String>): ByteArray? {
        val seed = SeedWords(words.size)
        words.forEach(seed::add)
        return seed.entropy()
    }

    private fun validateBip39Passphrase(use: Boolean, passphrase: String, confirmation: String) =
        validateBip39Passphrase(use, passphrase.toCharArray(), confirmation.toCharArray())

    // ==================== Passphrases ====================

    @Test
    fun everyPrintableAsciiCharacterIsAccepted() {
        val printable = (0x21..0x7e).map { it.toChar() }.joinToString("")
        assertNull(SeedTextRules.passphraseProblem(printable))
        assertNull(SeedTextRules.passphraseProblem("correct horse battery staple"))
        assertNull(SeedTextRules.passphraseProblem("a  b"))
        assertNull(SeedTextRules.passphraseProblem("TREZOR"))
    }

    @Test
    fun noPassphraseIsAccepted() {
        assertNull(SeedTextRules.passphraseProblem(""))
    }

    @Test
    fun anythingOutsidePrintableAsciiIsRefused() {
        for (passphrase in listOf(
            "café",              // precomposed é, which NFKD would change
            "café",        // e + combining acute
            "pass word",    // no-break space, which NFKD turns into a space
            "pass　word",    // ideographic space
            "ｐａｓｓ",          // fullwidth letters, which NFKD turns into ASCII
            "パスワード",
            "tab\there",
            "line\nbreak",
            "del\u007f",
            "nul\u0000",
            "emoji🔑",
        )) {
            assertEquals(passphrase, SeedTextRules.PASSPHRASE_NOT_ASCII, SeedTextRules.passphraseProblem(passphrase))
        }
    }

    @Test
    fun aSpaceAtEitherEndIsRefused() {
        for (passphrase in listOf(" secret", "secret ", " secret ", " ", "  ")) {
            assertEquals("'$passphrase'", SeedTextRules.PASSPHRASE_EDGE_SPACE, SeedTextRules.passphraseProblem(passphrase))
        }
    }

    @Test
    fun aCopyOfTheFieldIsJudgedAsItsTextIs() {
        // The screens check what is typed on a CharArray copy of the field, never made a String
        for (passphrase in listOf("", "TREZOR", "a  b", " secret", "secret ", " ", "café", "tab\there", "nul\u0000")) {
            assertEquals("'$passphrase'", SeedTextRules.passphraseProblem(passphrase), SeedTextRules.passphraseProblem(passphrase.toCharArray()))
        }
    }

    @Test
    fun theImportWizardRefusesWhatTheRulesRefuse() {
        assertEquals(SeedTextRules.PASSPHRASE_EDGE_SPACE, validateBip39Passphrase(true, "secret ", "secret "))
        assertEquals(SeedTextRules.PASSPHRASE_NOT_ASCII, validateBip39Passphrase(true, "café", "café"))
        assertNull(validateBip39Passphrase(true, "two words", "two words"))
        // A mismatch is still reported as one
        assertEquals("The two passphrases don't match.", validateBip39Passphrase(true, "secret", "secret "))
        assertNull(validateBip39Passphrase(false, " ignored ", ""))
    }

    // ==================== Words ====================

    @Test
    fun englishWordsAreAccepted() {
        assertTrue(words12.all { Bip39Seed.indexOf(it.toCharArray()) >= 0 })
        assertArrayEquals(ByteArray(16), entropy(words12))
    }

    @Test
    fun aWordOfAnotherWordlistIsRefused() {
        // First words of the Spanish, Italian, Czech and Portuguese BIP-39 lists, and an uppercase
        // English word, which the English list doesn't hold either
        for (word in listOf("ábaco", "abaco", "abdikace", "abacate", "ABANDON", "あいこくしん")) {
            val words = listOf(word) + words12.drop(1)
            assertEquals(word, -1, Bip39Seed.indexOf(word.toCharArray()))
            assertNull(word, entropy(words))
        }
        assertNull(entropy(emptyList()))
    }

    // ==================== Deriving the seed ====================

    @Test
    fun theSeedIsBip39s() {
        // BIP-39 English test vector: entropy 00..00, passphrase "TREZOR"
        val expected = "c55257c360c07c72029aebc1b53c05ed0362ada38ead3e3e9efa3708e53495531f09a6987599d18264c1e1c92f2cf141630c7a3c4ab7c81b2f001698e7463b04"
        assertEquals(expected, Bip39Seed.seed(entropy(words12)!!, "TREZOR".toCharArray()).joinToString("") { "%02x".format(it) })
        assertArrayEquals(io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(words12, "two words"), Bip39Seed.seed(entropy(words12)!!, "two words".toCharArray()))
    }

    @Test
    fun noSeedIsDerivedAgainstTheRules() {
        // A word of another list gives no entropy to derive from
        assertNull(entropy(listOf("ábaco") + words12.drop(1)))
        for (passphrase in listOf("secret ", " secret", "café")) {
            assertThrows("'$passphrase'", IllegalArgumentException::class.java) {
                Bip39Seed.seed(entropy(words12)!!, passphrase.toCharArray())
            }
        }
    }

    @Test
    fun theFingerprintPreviewShowsNothingForARefusedPassphrase() {
        val service = BitcoinService()
        assertTrue(service.fingerprint(entropy(words12)!!, "two words".toCharArray()) != null)
        assertNull(service.fingerprint(entropy(words12)!!, "two words ".toCharArray()))
        assertNull(service.fingerprint(entropy(words12)!!, "naïve".toCharArray()))
    }
}
