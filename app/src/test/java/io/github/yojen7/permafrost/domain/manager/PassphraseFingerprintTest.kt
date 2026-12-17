package io.github.yojen7.permafrost.domain.manager

import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.btc.MnemonicCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A wallet's passphrase is never stored: the vault holds the mnemonic's entropy alone, and the
 * wallet's master fingerprint, recorded at import, is what the passphrase entered on each open
 * must give. A passphrase that gives another fingerprint opens another wallet, so it is refused,
 * naming both fingerprints.
 */
class PassphraseFingerprintTest {

    @Test
    fun `source contract clears the prior result before the next check is scheduled`() {
        val path = "src/main/java/io/github/yojen7/permafrost/core/ui/dialogs/PassphraseDialog.kt"
        val dialog = java.io.File(path).readText()
        assertTrue(dialog.contains("if (!field.wiping) recheck()"))
        val reset = dialog.substringAfter("private fun recheck() {")
            .substringBefore("pending = scope.launch")
        assertTrue(reset.contains("positive.isEnabled = false"))
        assertTrue(reset.contains("fingerprint.text = null"))
        assertTrue(reset.lines().any { it.trim() == "fingerprintRow.visibility = View.INVISIBLE" })
    }

    private val bitcoinService = BitcoinService()
    private val mnemonic = List(11) { "abandon" } + "about"

    /** The fingerprint recorded at import: of the mnemonic's entropy (all zero) with [passphrase]. */
    private fun recordedAtImport(passphrase: String) = bitcoinService.fingerprint(ByteArray(16), passphrase.toCharArray())

    /** The fingerprint of the seed of mnemonic + [passphrase], derived by bitcoin-kmp's own MnemonicCode. */
    private fun fingerprintOfSeed(passphrase: String): String? {
        val seed = io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(mnemonic, passphrase)
        return try {
            bitcoinService.fingerprint(seed)
        } finally {
            seed.fill(0)
        }
    }

    @Test
    fun theSessionSeedGivesTheFingerprintRecordedAtImport() {
        // At import: the fingerprint of mnemonic + passphrase
        val recorded = recordedAtImport("secret")
        assertNotNull(recorded)

        // On open: the seed of mnemonic + the entered passphrase, checked against it
        assertEquals(recorded, fingerprintOfSeed("secret"))
        assertNull(PassphraseManager.fingerprintMismatch(fingerprintOfSeed("secret")!!, recorded!!))
    }

    @Test
    fun aMistypedPassphraseIsRefusedNamingBothFingerprints() {
        val recorded = recordedAtImport("secret")!!
        val typo = fingerprintOfSeed("secrte")!!
        assertNotEquals(recorded, typo)

        val refusal = PassphraseManager.fingerprintMismatch(typo, recorded)
        assertNotNull(refusal)
        assertTrue(refusal!!, refusal.contains(typo.uppercase()))
        assertTrue(refusal, refusal.contains(recorded.uppercase()))
        assertTrue(refusal, refusal.contains("Check for a typo"))
    }

    @Test
    fun theStoredSeedAloneIsAnotherWallet() {
        // The stored entropy alone gives the empty passphrase's fingerprint, not the wallet's
        val recorded = recordedAtImport("secret")!!
        assertEquals("73c5da0a", fingerprintOfSeed(""))
        assertNotNull(PassphraseManager.fingerprintMismatch("73c5da0a", recorded))
    }

    @Test
    fun fingerprintsAreComparedIgnoringCase() {
        assertNull(PassphraseManager.fingerprintMismatch("73C5DA0A", "73c5da0a"))
    }
}
