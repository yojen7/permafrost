package com.gorunjinian.metrovault.domain.manager

import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import com.gorunjinian.vaultovich.MnemonicCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A wallet's passphrase is never stored: its key holds the seed of the mnemonic alone, and the
 * wallet's master fingerprint, recorded at import, is what the passphrase entered on each open
 * must give. A passphrase that gives another fingerprint opens another wallet, so it is refused,
 * naming both fingerprints.
 */
class PassphraseFingerprintTest {

    private val bitcoinService = BitcoinService()
    private val mnemonic = List(11) { "abandon" } + "about"

    private fun seedHex(passphrase: String): String {
        val seed = MnemonicCode.toSeed(mnemonic, passphrase)
        return try {
            seed.toHexString()
        } finally {
            seed.fill(0)
        }
    }

    @Test
    fun theSessionSeedGivesTheFingerprintRecordedAtImport() {
        // At import: the fingerprint of mnemonic + passphrase
        val recorded = bitcoinService.calculateFingerprint(mnemonic, "secret")
        assertNotNull(recorded)

        // On open: the seed of mnemonic + the entered passphrase, checked against it
        assertEquals(recorded, bitcoinService.calculateFingerprintFromSeed(seedHex("secret")))
        assertNull(PassphraseManager.fingerprintMismatch(bitcoinService.calculateFingerprintFromSeed(seedHex("secret"))!!, recorded!!))
    }

    @Test
    fun aMistypedPassphraseIsRefusedNamingBothFingerprints() {
        val recorded = bitcoinService.calculateFingerprint(mnemonic, "secret")!!
        val typo = bitcoinService.calculateFingerprintFromSeed(seedHex("secrte"))!!
        assertNotEquals(recorded, typo)

        val refusal = PassphraseManager.fingerprintMismatch(typo, recorded)
        assertNotNull(refusal)
        assertTrue(refusal!!, refusal.contains(typo.uppercase()))
        assertTrue(refusal, refusal.contains(recorded.uppercase()))
        assertTrue(refusal, refusal.contains("Check for a typo"))
    }

    @Test
    fun theStoredSeedAloneIsAnotherWallet() {
        // The base seed the key stores gives the empty passphrase's fingerprint, not the wallet's
        val recorded = bitcoinService.calculateFingerprint(mnemonic, "secret")!!
        assertEquals("73c5da0a", bitcoinService.calculateFingerprintFromSeed(seedHex("")))
        assertNotNull(PassphraseManager.fingerprintMismatch("73c5da0a", recorded))
    }

    @Test
    fun fingerprintsAreComparedIgnoringCase() {
        assertNull(PassphraseManager.fingerprintMismatch("73C5DA0A", "73c5da0a"))
    }
}
