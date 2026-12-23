package io.github.yojen7.permafrost.feature.transaction

import io.github.yojen7.permafrost.bitcoin.walletKey
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.feature.transaction.components.lockTimeText
import io.github.yojen7.permafrost.feature.transaction.components.sequenceText
import io.github.yojen7.permafrost.feature.transaction.components.feeNote
import io.github.yojen7.permafrost.feature.transaction.components.feeHint
import io.github.yojen7.permafrost.feature.transaction.components.reviewSummary
import io.github.yojen7.permafrost.feature.transaction.components.ReviewSummary
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

/**
 * Two lines of the review that the screen only prints: why a fee is not shown as fact, and the
 * transaction's lock time.
 *
 * The fee line "Previous transactions are missing" is still reached. A transaction of several inputs
 * of this wallet, none with its previous transaction, opens the review with its declared fee,
 * unverified; the signing gate refuses it there, so Sign is disabled and that fee is never signed.
 */
class ReviewFeeNoteTest {

    private val savedLocale = Locale.getDefault()
    private val savedZone = TimeZone.getDefault()

    @After
    fun restoreRegion() {
        Locale.setDefault(savedLocale)
        TimeZone.setDefault(savedZone)
    }

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "), "")
    )
    private val fingerprint = master.fingerprint()
    private val account = "m/84'/0'/0'"
    private fun key(path: String) = master.derivePrivateKey(KeyPath(path)).publicKey

    /** A transaction paying [amount] to this wallet's receive address [index]. */
    private fun previous(index: Int, amount: Long) = Transaction(
        2,
        listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
        listOf(TxOut(Satoshi(amount), Script.pay2wpkh(key("$account/0/$index")))),
        0
    )

    /**
     * A PSBT spending one 1 BTC coin of this wallet for each of [withPrevTx], which says whether
     * that input carries its previous transaction; 0.1 BTC is paid away and 0.4 BTC is change.
     */
    private fun psbt(withPrevTx: List<Boolean>, lockTime: Long = 0): Psbt {
        val coins = withPrevTx.indices.map { previous(it, 100_000_000) }
        val tx = Transaction(
            2,
            coins.map { TxIn(OutPoint(it, 0L), ByteVector.empty, 0xfffffffdL) },
            listOf(
                TxOut(Satoshi(10_000_000), Script.pay2wpkh(key("m/84'/0'/5'/0/0"))),
                TxOut(Satoshi(40_000_000), Script.pay2wpkh(key("$account/1/0"))),
            ),
            lockTime
        )
        val inputs = coins.mapIndexed { index, coin ->
            Input.WitnessInput.PartiallySignedWitnessInput(
                coin.txOut[0], if (withPrevTx[index]) coin else null, null, emptyMap(),
                mapOf(key("$account/0/$index") to KeyPathWithMaster(fingerprint, KeyPath("$account/0/$index"))),
                null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
            )
        }
        val outputs = tx.txOut.map { Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()) }
        return Psbt(Global(0, tx, emptyList(), emptyList()), inputs, outputs)
    }

    /** [psbt] reviewed through the door, by the mainnet wallet at [account]. */
    private fun review(psbt: Psbt): Review {
        val review = Signer.review(Psbt.write(psbt).toByteArray(), walletKey(master, false))
        assertTrue("the review read no details: $review", review is Review.Readable)
        return review
    }

    private fun details(psbt: Psbt): PsbtDetails = (review(psbt) as Review.Readable).details

    private fun refusal(psbt: Psbt) = (review(psbt) as Review.Readable).refusal

    // ==================== The line under an unverified fee ====================

    @Test
    fun severalInputsWithoutPreviousTransactionsStillOpenTheReviewWithTheLine() {
        val psbt = psbt(withPrevTx = listOf(false, false))

        // The review opens: there are details, with the declared fee marked unverified
        val details = details(psbt)
        assertEquals(150_000_000L, details.fee)
        assertFalse(details.feeVerified)
        assertTrue(details.amountsInRange)
        assertEquals("Previous transactions are missing, so this fee is only what the PSBT claims.", feeNote(details))

        // And Sign is disabled on it: the gate refuses the PSBT for exactly that
        val refusal = refusal(psbt)
        assertNotNull("the signing gate did not refuse it", refusal)
        assertEquals(
            listOf(InputSigningRefusal.MissingPreviousTransaction(0), InputSigningRefusal.MissingPreviousTransaction(1)),
            refusal!!.inputs
        )
        assertTrue(refusal.reviewMessage, "In Sparrow, import this wallet's keystore through the Jade pane" in refusal.reviewMessage)
    }

    @Test
    fun oneInputWithoutItsPreviousTransactionIsEnoughForTheLine() {
        val psbt = psbt(withPrevTx = listOf(true, false))

        assertEquals("Previous transactions are missing, so this fee is only what the PSBT claims.", feeNote(details(psbt)))
        assertEquals(listOf(InputSigningRefusal.MissingPreviousTransaction(1)), refusal(psbt)!!.inputs)
    }

    @Test
    fun verifiedFeesDistinguishMultipleAndSingleInputs() {
        val multiple = psbt(withPrevTx = listOf(true, true))
        val single = psbt(withPrevTx = listOf(false))
        for (psbt in listOf(multiple, single)) {
            assertTrue(details(psbt).feeVerified)
            assertNull(refusal(psbt))
        }
        assertNull(feeNote(details(multiple)))
        assertNull(feeHint(details(multiple), refused = false))
        assertNull(feeNote(details(single)))
        assertEquals(
            "One input: the signature covers its amount. If the PSBT misstates it, the signed transaction won't be valid.",
            feeHint(details(single), refused = false),
        )
        assertNull(feeHint(details(single), refused = true))
        assertEquals(ReviewSummary.FeeLabel.FEE, reviewSummary(details(single), emptyList(), refused = false).feeLabel)
    }

    @Test
    fun oneLegacyInputHasNoSignatureAmountHint() {
        val coin = Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
            listOf(TxOut(Satoshi(100_000_000), Script.pay2pkh(key("$account/0/0")))),
            0,
        )
        val base = psbt(withPrevTx = listOf(false))
        val tx = base.global.tx.copy(txIn = listOf(TxIn(OutPoint(coin, 0L), ByteVector.empty, 0xfffffffdL)))
        val input = Input.NonWitnessInput.PartiallySignedNonWitnessInput(
            coin, 0, null, emptyMap(),
            mapOf(key("$account/0/0") to KeyPathWithMaster(fingerprint, KeyPath("$account/0/0"))),
            null, emptySet(), emptySet(), emptySet(), emptySet(), emptyList(),
        )
        val details = details(Psbt(Global(0, tx, emptyList(), emptyList()), listOf(input), base.outputs))
        assertTrue(details.feeVerified)
        assertNull(details.virtualSize)
        assertNull(feeHint(details, refused = false))
    }

    @Test
    fun theAddressBoundNoteNamesTheClaimAndTheScanLimit() {
        assertEquals(
            "The PSBT marks this as this wallet's, past the first 2,000 addresses of its branch: " +
                "your wallets may never look this far for these coins.",
            untrackedIndexNote(),
        )
    }

    // ==================== Version, sequences and lock time ====================

    @Test
    fun theReviewCarriesVersionAndEverySequence() {
        val base = psbt(withPrevTx = listOf(true, true))
        val tx = base.global.tx.copy(
            version = 1,
            txIn = base.global.tx.txIn.mapIndexed { index, input ->
                input.copy(sequence = if (index == 0) 1L else 0x80000001L)
            },
        )
        val details = details(base.copy(global = base.global.copy(tx = tx)))
        assertEquals(1L, details.version)
        assertEquals(listOf(1L, 0x80000001L), details.inputs.map { it.sequence })
    }

    @Test
    fun onlyNonDefaultSequencesGetTextAndRelativeLocksFollowBip68() {
        assertNull(sequenceText(2, 0xfffffffdL))
        assertEquals("sequence 0x1; relative lock: 1 block", sequenceText(2, 1))
        assertEquals("sequence 0x400002; relative lock: 1,024 seconds", sequenceText(2, 0x00400002L))
        assertEquals("sequence 0x1", sequenceText(1, 1))
        assertEquals("sequence 0x80000001", sequenceText(2, 0x80000001L))
        assertEquals("sequence 0x0", sequenceText(2, 0))
    }

    @Test
    fun theReviewKeepsTheLargestUnsignedLockTime() {
        assertEquals(0xffffffffL, details(psbt(withPrevTx = listOf(true), lockTime = 0xffffffffL)).lockTime)
    }

    @Test
    fun aLockTimeIsABlockHeightOrATimeAndNothingWhenZero() {
        for (locale in listOf(Locale.US, Locale.GERMANY, Locale.forLanguageTag("ar-EG"), Locale.forLanguageTag("hi-IN-u-nu-deva"))) {
            Locale.setDefault(locale)
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kathmandu"))
            assertNull("$locale", lockTimeText(0, listOf(0)))
            assertEquals("$locale", "Block 1", lockTimeText(1, listOf(0)))
            assertEquals("$locale", "Block 884,123", lockTimeText(884_123, listOf(0)))
            assertEquals("$locale", "Block 499,999,999", lockTimeText(499_999_999, listOf(0)))
            // From 500,000,000 on it is a time, shown in UTC
            assertEquals("$locale", "1985-11-05 00:53:20 UTC", lockTimeText(500_000_000, listOf(0)))
            assertEquals("$locale", "2027-01-15 08:00:00 UTC", lockTimeText(1_800_000_000, listOf(0)))
            assertEquals("$locale", "2027-01-15 08:00:59 UTC", lockTimeText(1_800_000_059, listOf(0)))
            assertEquals("$locale", "2106-02-07 06:28:15 UTC", lockTimeText(0xffffffffL, listOf(0)))
        }
        assertEquals("Block 100 (not in force)", lockTimeText(100, listOf(0xffffffffL, 0xffffffffL)))
        assertEquals("Block 100", lockTimeText(100, listOf(0xffffffffL, 0)))
        assertNull(lockTimeText(0, listOf(0xffffffffL)))
    }
}
