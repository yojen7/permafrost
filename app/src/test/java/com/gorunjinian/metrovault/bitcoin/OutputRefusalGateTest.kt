package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.domain.bitcoin.carried.OutputOwnership
import com.gorunjinian.metrovault.domain.bitcoin.carried.verifyOutput
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.psbt.KeyPathWithMaster
import fr.acinq.bitcoin.psbt.Psbt
import fr.acinq.bitcoin.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An output the PSBT passes off as this wallet's (M1), or one that pays this wallet at address
 * index 2000 or more (M2), stops the whole transaction, at review (the signing gate, as
 * `Wallet.signingRefusal` asks it) and again at signing (`PsbtSigner`, which then signs nothing),
 * and the review flags that same output. On copies of KAT kat-06 ([Kat06]) for the testnet wallet
 * of the test mnemonic; kat-06 itself signs.
 */
class OutputRefusalGateTest {

    private val falseClaim =
        "Output #1: The PSBT marks this output as this wallet's, but it doesn't pay this wallet. " +
            "Permafrost won't sign a transaction that passes off another address as the wallet's own."

    private fun untracked(address: String) =
        "Output #1: This output pays this wallet's $address. Permafrost shows and checks only the " +
            "first 2000 addresses of each branch (#0 to #1999), and your wallets may never look this " +
            "far for these coins, so it refused."

    /** The refusal at review and at signing, which must be the same; null when both sign. */
    private fun refusal(psbt: Psbt): String? {
        val atReview = Kat06.gate(psbt)
        val signed = Kat06.sign(psbt)
        if (atReview == null) {
            assertTrue("the review offers Sign, so the signer signs: $signed", signed is Either.Right)
            return null
        }
        assertTrue("the review refuses, so the signer signs nothing: $signed", signed is Either.Left)
        assertEquals(atReview, (signed as Either.Left).value)
        return atReview.message
    }

    // ==================== M1: a false claim ====================

    @Test
    fun kat06Signs() {
        assertNull(refusal(Kat06.psbt))
    }

    @Test
    fun aFalseChangeClaimIsRefusedAtReviewAndAtSigning() {
        // The change entry names this wallet's change key 1/0, but the output pays someone else
        assertEquals(falseClaim, refusal(Kat06.falseChangeClaim()))
    }

    @Test
    fun theReviewFlagsTheOutputTheGateRefuses() {
        val rows = Kat06.review(Kat06.falseChangeClaim())
        assertTrue(rows[1].claimMismatch)
        assertTrue("the payment is not flagged", !rows[0].claimMismatch)
    }

    @Test
    fun aClaimThatDerivesIsNotRefused() {
        assertNull(refusal(Kat06.changeAt(1, 57)))
        assertNull(refusal(Kat06.changeAt(0, 3)))
    }

    @Test
    fun anOutputWithoutAnEntryIsNotRefused() {
        // Someone else's address, or this wallet's that the coordinator didn't declare
        assertNull(refusal(Kat06.withOutput(1, Script.pay2wpkh(Kat06.stranger), emptyMap())))
        assertNull(refusal(Kat06.changeAt(1, 5, declared = false)))
    }

    @Test
    fun aWrongEntryOnAnOutputThatPaysThisWalletIsNotRefused() {
        // The entry names change key 1/0, but the output pays change address 1/5: the claim is
        // wrong, but the coins come back to an address the gap scan finds, and the review shows it
        val wrongEntry = Kat06.withOutput(1, Script.pay2wpkh(Kat06.key(1, 5)), Kat06.claim(Kat06.key(1, 0), 1, 0))
        assertTrue(wrongEntry.verifyOutput(1, Kat06.account) is OutputOwnership.Mismatch)

        assertNull(refusal(wrongEntry))
        val rows = Kat06.review(wrongEntry)
        assertTrue(!rows[1].claimMismatch)
        assertTrue(rows[1].isOurAddress)
    }

    @Test
    fun anEntryForAnotherAccountOfTheSeedIsRefused() {
        // A true entry, but for account 1 of this seed: not this wallet's address
        val otherAccount = KeyPath("m/84'/1'/1'")
        val key = Kat06.master.derivePrivateKey(otherAccount.append(listOf(1L, 0L))).publicKey
        val entry = mapOf(key to KeyPathWithMaster(Kat06.fingerprint, otherAccount.append(listOf(1L, 0L))))

        assertEquals(falseClaim, refusal(Kat06.withOutput(1, Script.pay2wpkh(key), entry)))
    }

    @Test
    fun twoFalseClaimsAreNamedTogether() {
        val claim = Kat06.claim(Kat06.key(1, 0), 1, 0)
        val another = DeterministicWallet.generate(ByteArray(32) { 9 }).publicKey
        val both = Kat06.withOutput(1, Script.pay2wpkh(another), claim, base = Kat06.withOutput(0, Script.pay2wpkh(Kat06.stranger), claim))

        assertEquals(
            "Outputs #0 and #1: The PSBT marks these outputs as this wallet's, but they don't pay this " +
                "wallet. Permafrost won't sign a transaction that passes off other addresses as the wallet's own.",
            refusal(both)
        )
    }

    // ==================== M2: an address index no wallet scans ====================

    @Test
    fun changeAtIndex1999SignsAnd2000Refuses() {
        assertNull(refusal(Kat06.changeAt(1, 1_999)))
        assertEquals(untracked("change address #2000"), refusal(Kat06.changeAt(1, 2_000)))
    }

    @Test
    fun receiveAtIndex1999SignsAnd2000Refuses() {
        assertNull(refusal(Kat06.changeAt(0, 1_999)))
        assertEquals(untracked("receive address #2000"), refusal(Kat06.changeAt(0, 2_000)))
    }

    @Test
    fun theDeepestIndexRefuses() {
        val far = DeterministicWallet.hardenedKeyIndex - 1  // 2^31 - 1
        assertEquals(untracked("change address #$far"), refusal(Kat06.changeAt(1, far)))
    }

    @Test
    fun theReviewFlagsTheUntrackedOutputWithItsIndex() {
        val rows = Kat06.review(Kat06.changeAt(1, 2_000))
        assertTrue(rows[1].untrackedIndex)
        assertEquals("CHANGE #2000", rows[1].addressLabel)
        assertTrue("counted as sent", !rows[1].isOurAddress)
        assertEquals("CHANGE #1999", Kat06.review(Kat06.changeAt(1, 1_999))[1].addressLabel)
    }

    @Test
    fun anOutputWithoutAnEntryIsJudgedByTheScanAlone() {
        // No entry, so nothing to prove: the gap scan places it below 2000, where it signs and the
        // review shows its index, or not at all, where it is a payment like any other, counted as sent
        assertNull(refusal(Kat06.changeAt(1, 1_999, declared = false)))
        assertEquals("CHANGE #1999", Kat06.review(Kat06.changeAt(1, 1_999, declared = false))[1].addressLabel)

        val deep = Kat06.changeAt(1, 2_000, declared = false)
        assertNull(refusal(deep))
        val row = Kat06.review(deep)[1]
        assertTrue(!row.isOurAddress && !row.untrackedIndex && !row.claimMismatch)
        assertNull(row.addressLabel)
    }
}
