package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.internal.OutputOwnership
import io.github.yojen7.permafrost.signer.internal.verifyOutput
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.btc.pay2sh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An output the PSBT passes off as this wallet's (M1), or one that pays this wallet at address
 * index 2000 or more (M2), stops the whole transaction, at review (the signing gate, as
 * `Wallet.signingRefusal` asks it) and again at signing (`PsbtSigner`, which then signs nothing),
 * and the review flags that same output (`PsbtOutputClassifier.classify`, as
 * `Signer.review` calls it, from the same master key and scope). On copies of KAT
 * kat-06 ([Kat06]) for the testnet wallet of the test mnemonic; kat-06 itself signs.
 */
class OutputRefusalGateTest {

    private val falseClaim =
        "Output #1: The PSBT marks this output as this wallet's, but it doesn't pay this wallet: someone " +
            "may be trying to pass off their address as your change. Don't use this transaction, and " +
            "check the computer that made it."

    private fun untracked(address: String) =
        "Output #1: This output pays this wallet's $address. Permafrost shows only the first 2,000 " +
            "addresses of each branch (#0 to #1,999). Other wallets may not look further, so coins sent " +
            "here could be missed. In Sparrow, send to an address below #2,000."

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
        val owners = Kat06.ownership(Kat06.falseChangeClaim())
        assertEquals(PsbtOutputOwnership.ClaimMismatch, owners[1])
        assertTrue("the payment is not flagged", owners[0] != PsbtOutputOwnership.ClaimMismatch)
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
        assertEquals(PsbtOutputOwnership.Ours(isChange = true, index = 5), Kat06.ownership(wrongEntry)[1])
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
                "wallet: someone may be trying to pass off their addresses as your change. Don't use this " +
                "transaction, and check the computer that made it.",
            refusal(both)
        )
    }

    // ==================== M2: an address index no wallet scans ====================

    @Test
    fun changeAtIndex1999SignsAnd2000Refuses() {
        assertNull(refusal(Kat06.changeAt(1, 1_999)))
        assertEquals(untracked("change address #2,000"), refusal(Kat06.changeAt(1, 2_000)))
    }

    @Test
    fun receiveAtIndex1999SignsAnd2000Refuses() {
        assertNull(refusal(Kat06.changeAt(0, 1_999)))
        assertEquals(untracked("receive address #2,000"), refusal(Kat06.changeAt(0, 2_000)))
    }

    @Test
    fun theDeepestIndexRefuses() {
        val far = DeterministicWallet.hardenedKeyIndex - 1  // 2^31 - 1
        assertEquals(untracked("change address #2,147,483,647"), refusal(Kat06.changeAt(1, far)))
    }

    @Test
    fun theReviewFlagsTheUntrackedOutputWithItsIndex() {
        // Shown as "CHANGE #2000", counted as sent (the app's ReviewAddressIndexTest)
        assertEquals(PsbtOutputOwnership.UntrackedIndex(isChange = true, index = 2_000), Kat06.ownership(Kat06.changeAt(1, 2_000))[1])
        assertEquals(PsbtOutputOwnership.Ours(isChange = true, index = 1_999), Kat06.ownership(Kat06.changeAt(1, 1_999))[1])
    }

    @Test
    fun anOutputWithoutAnEntryIsJudgedByTheScanAlone() {
        // No entry, so nothing to prove: the gap scan places it below 2000, where it signs and the
        // review shows its index, or not at all, where it is a payment like any other, counted as sent
        assertNull(refusal(Kat06.changeAt(1, 1_999, declared = false)))
        assertEquals(PsbtOutputOwnership.Ours(isChange = true, index = 1_999), Kat06.ownership(Kat06.changeAt(1, 1_999, declared = false))[1])

        val deep = Kat06.changeAt(1, 2_000, declared = false)
        assertNull(refusal(deep))
        assertEquals(PsbtOutputOwnership.External, Kat06.ownership(deep)[1])
    }

    // ==================== Entries a coordinator can write ====================

    /**
     * The review flags exactly the outputs the gate refuses, as the gate refuses them: "NOT YOURS"
     * for a false claim, the untracked flag for an index past the bound.
     */
    private fun assertReviewAgrees(psbt: Psbt) {
        val refused = Kat06.gate(psbt)?.outputs.orEmpty()
        Kat06.ownership(psbt).forEachIndexed { index, owner ->
            val claim = refused.any { it is OutputSigningRefusal.ClaimMismatch && it.outputIndex == index }
            val untracked = refused.any { it is OutputSigningRefusal.UntrackedIndex && it.outputIndex == index }
            assertEquals("output #$index: NOT YOURS", claim, owner == PsbtOutputOwnership.ClaimMismatch)
            assertEquals("output #$index: untracked", untracked, owner is PsbtOutputOwnership.UntrackedIndex)
        }
    }

    /** An entry naming this seed's [key] at [path] (any path), under this seed's fingerprint. */
    private fun entry(key: PublicKey, path: KeyPath): Pair<PublicKey, KeyPathWithMaster> = key to KeyPathWithMaster(Kat06.fingerprint, path)

    private fun path(vararg below: Long): KeyPath = Kat06.accountPath.append(below.toList())

    @Test
    fun aTrueEntryBesideAFalseOneProvesTheOutput() {
        // Change #5, declared twice: truly, and as change key 1/0, which it doesn't pay; in either order
        val key = Kat06.key(1, 5)
        val falseEntry = entry(Kat06.key(1, 0), path(1, 0))
        val trueEntry = entry(key, path(1, 5))
        for (entries in listOf(mapOf(falseEntry, trueEntry), mapOf(trueEntry, falseEntry))) {
            val psbt = Kat06.withOutput(1, Script.pay2wpkh(key), entries)
            assertNull(refusal(psbt))
            assertEquals(PsbtOutputOwnership.Ours(isChange = true, index = 5), Kat06.ownership(psbt)[1])
            assertReviewAgrees(psbt)
        }
    }

    @Test
    fun aTrueEntryBesideAFalseOneProvesAnIndexTheScanCannotReach() {
        // Change #2,500: only the true entry can place it, so a false entry read first must not
        // decide; the output is then refused as untracked, not as a false claim
        val key = Kat06.key(1, 2_500)
        val falseEntry = entry(Kat06.key(1, 0), path(1, 0))
        val trueEntry = entry(key, path(1, 2_500))
        for (entries in listOf(mapOf(falseEntry, trueEntry), mapOf(trueEntry, falseEntry))) {
            val psbt = Kat06.withOutput(1, Script.pay2wpkh(key), entries)
            assertEquals(untracked("change address #2,500"), refusal(psbt))
            assertEquals(PsbtOutputOwnership.UntrackedIndex(isChange = true, index = 2_500), Kat06.ownership(psbt)[1])
            assertReviewAgrees(psbt)
        }
    }

    @Test
    fun twoFalseEntriesOnOneOutputAreAFalseClaim() {
        val psbt = Kat06.withOutput(
            1, Script.pay2wpkh(Kat06.stranger), mapOf(entry(Kat06.key(1, 0), path(1, 0)), entry(Kat06.key(1, 1), path(1, 1)))
        )
        assertEquals(falseClaim, refusal(psbt))
        assertEquals(PsbtOutputOwnership.ClaimMismatch, Kat06.ownership(psbt)[1])
        assertReviewAgrees(psbt)
    }

    @Test
    fun aHardenedIndexOrBranchIsAFalseClaim() {
        // The key really is this seed's at that path, but only a private key derives it: no address
        for (hardened in listOf(path(1, DeterministicWallet.hardened(5)), path(DeterministicWallet.hardened(1), 5))) {
            val key = Kat06.master.derivePrivateKey(hardened).publicKey
            val psbt = Kat06.withOutput(1, Script.pay2wpkh(key), mapOf(entry(key, hardened)))
            assertEquals("$hardened", falseClaim, refusal(psbt))
            assertEquals("$hardened", PsbtOutputOwnership.ClaimMismatch, Kat06.ownership(psbt)[1])
            assertReviewAgrees(psbt)
        }
    }

    @Test
    fun theLargestPathElementIsAFalseClaim() {
        // m/84'/1'/0'/1/0xFFFFFFFF, the hardened index 2^31 - 1 (PathElementFactsTest)
        val largest = path(1, 0xFFFF_FFFFL)
        val key = Kat06.master.derivePrivateKey(largest).publicKey
        val psbt = Kat06.withOutput(1, Script.pay2wpkh(key), mapOf(entry(key, largest)))
        assertEquals(falseClaim, refusal(psbt))
        assertReviewAgrees(psbt)
    }

    @Test
    fun aPathOneElementShortIsAFalseClaim() {
        // m/84'/1'/0'/1: the change branch's own key, a true entry, but no address
        val key = Kat06.accountKey.derivePublicKey(1L).publicKey
        val psbt = Kat06.withOutput(1, Script.pay2wpkh(key), mapOf(entry(key, path(1))))
        assertEquals(falseClaim, refusal(psbt))
        assertEquals(PsbtOutputOwnership.ClaimMismatch, Kat06.ownership(psbt)[1])
        assertReviewAgrees(psbt)
    }

    @Test
    fun aPathOneElementLongIsAFalseClaim() {
        // m/84'/1'/0'/1/5/0, a true entry for a key no address has
        val deeper = Kat06.accountKey.derivePublicKey(listOf(1L, 5L, 0L)).publicKey
        val consistent = Kat06.withOutput(1, Script.pay2wpkh(deeper), mapOf(entry(deeper, path(1, 5, 0))))
        assertEquals(falseClaim, refusal(consistent))
        assertReviewAgrees(consistent)

        // Change #2,500's key, declared one element deeper than it is: the path is no address
        // path, so the entry proves nothing, and the scan doesn't reach #2,500
        val key = Kat06.key(1, 2_500)
        val misplaced = Kat06.withOutput(1, Script.pay2wpkh(key), mapOf(entry(key, path(1, 2_500, 0))))
        assertEquals(falseClaim, refusal(misplaced))
        assertEquals(PsbtOutputOwnership.ClaimMismatch, Kat06.ownership(misplaced)[1])
        assertReviewAgrees(misplaced)
    }

    @Test
    fun branch2IsAFalseClaim() {
        // m/84'/1'/0'/2/5: the account's key there, a true entry, but on neither branch
        val key = Kat06.accountKey.derivePublicKey(listOf(2L, 5L)).publicKey
        val psbt = Kat06.withOutput(1, Script.pay2wpkh(key), mapOf(entry(key, path(2, 5))))
        assertEquals(falseClaim, refusal(psbt))
        assertReviewAgrees(psbt)
    }

    @Test
    fun theSameScriptTwiceWithATrueEntryAndAFalseOne() {
        // Both outputs pay change #5; one says so, the other names change key 1/0. The false one is
        // placed by the scan, which keys what it finds by script: both are this wallet's #5
        val key = Kat06.key(1, 5)
        val trueEntry = mapOf(entry(key, path(1, 5)))
        val falseEntry = mapOf(entry(Kat06.key(1, 0), path(1, 0)))
        for ((first, second) in listOf(trueEntry to falseEntry, falseEntry to trueEntry)) {
            val psbt = Kat06.withOutput(1, Script.pay2wpkh(key), second, base = Kat06.withOutput(0, Script.pay2wpkh(key), first))
            assertNull(refusal(psbt))
            assertEquals(List(2) { PsbtOutputOwnership.Ours(isChange = true, index = 5) }, Kat06.ownership(psbt))
            assertReviewAgrees(psbt)
        }
    }

    @Test
    fun ourKeyInAScriptTheWalletDoesNotMakeIsAFalseClaim() {
        // A true entry for change #5, but the output pays that key as P2PKH or P2SH-P2WPKH: no
        // address of this wallet, whose scan looks for P2WPKH only
        val key = Kat06.key(1, 5)
        for (script in listOf(Script.pay2pkh(key), Script.pay2sh(Script.pay2wpkh(key)))) {
            val psbt = Kat06.withOutput(1, script, Kat06.claim(key, 1, 5))
            assertEquals(falseClaim, refusal(psbt))
            assertEquals(PsbtOutputOwnership.ClaimMismatch, Kat06.ownership(psbt)[1])
            assertReviewAgrees(psbt)
        }
    }

    @Test
    fun aZeroValueOutputWithAFalseEntryIsAFalseClaim() {
        val psbt = Kat06.withOutput(1, Script.pay2wpkh(Kat06.stranger), Kat06.claim(Kat06.key(1, 0), 1, 0), amount = Satoshi(0))
        assertEquals(falseClaim, refusal(psbt))
        assertEquals(PsbtOutputOwnership.ClaimMismatch, Kat06.ownership(psbt)[1])
        assertReviewAgrees(psbt)
    }
}
