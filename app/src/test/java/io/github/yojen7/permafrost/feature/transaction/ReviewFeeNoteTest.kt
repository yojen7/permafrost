package io.github.yojen7.permafrost.feature.transaction

import io.github.yojen7.permafrost.bitcoin.walletKey
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.internal.WalletSigningService
import io.github.yojen7.permafrost.signer.internal.PsbtAnalyzer
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.feature.transaction.components.lockTimeText
import io.github.yojen7.permafrost.feature.transaction.components.unverifiedFeeNote
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.MnemonicCode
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
 * The fee line "Previous transactions missing" is still reached. A transaction of several inputs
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
    private val fingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey)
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

    private fun details(psbt: Psbt): PsbtDetails {
        val details = PsbtAnalyzer.getPsbtDetails(psbt, isTestnet = false)
        assertNotNull("the analyzer returned no details", details)
        return details!!
    }

    private fun refusal(psbt: Psbt) =
        SigningGate.check(psbt, walletKey(master, false), scope = WalletSigningService.singleSigScope(account)).left

    private fun details(fee: Long?, feeVerified: Boolean, amountsInRange: Boolean = true) = PsbtDetails(
        inputs = emptyList(),
        outputs = emptyList(),
        fee = fee,
        feeVerified = feeVerified,
        amountsInRange = amountsInRange,
        virtualSize = 141,
    )

    // ==================== The line under an unverified fee ====================

    @Test
    fun severalInputsWithoutPreviousTransactionsStillOpenTheReviewWithTheLine() {
        val psbt = psbt(withPrevTx = listOf(false, false))

        // The review opens: there are details, with the declared fee marked unverified
        val details = details(psbt)
        assertEquals(150_000_000L, details.fee)
        assertFalse(details.feeVerified)
        assertTrue(details.amountsInRange)
        assertEquals("Previous transactions missing; correct only if you sign these inputs once.", unverifiedFeeNote(details))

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

        assertEquals("Previous transactions missing; correct only if you sign these inputs once.", unverifiedFeeNote(details(psbt)))
        assertEquals(listOf(InputSigningRefusal.MissingPreviousTransaction(1)), refusal(psbt)!!.inputs)
    }

    @Test
    fun aVerifiedFeeHasNoLine() {
        // Every previous transaction is there, or there is one input only: signed, and no line
        for (psbt in listOf(psbt(withPrevTx = listOf(true, true)), psbt(withPrevTx = listOf(false)))) {
            val details = details(psbt)
            assertTrue(details.feeVerified)
            assertNull(unverifiedFeeNote(details))
            assertNull(refusal(psbt))
        }
    }

    @Test
    fun anUnknownOrImpossibleFeeSaysWhy() {
        assertEquals(
            "An input does not state its amount, so the fee cannot be worked out.",
            unverifiedFeeNote(details(fee = null, feeVerified = false))
        )
        // Out of range comes first: the fee is then unknown as well
        assertEquals(
            "The amounts add up to more than 21 million BTC, so this transaction can never be valid.",
            unverifiedFeeNote(details(fee = null, feeVerified = false, amountsInRange = false))
        )
        assertNull(unverifiedFeeNote(details(fee = 141, feeVerified = true)))
    }

    // ==================== The lock time ====================

    @Test
    fun theReviewCarriesTheTransactionsLockTime() {
        assertEquals(0L, details(psbt(withPrevTx = listOf(true))).lockTime)
        assertEquals(884_123L, details(psbt(withPrevTx = listOf(true), lockTime = 884_123)).lockTime)
        assertEquals(0xffffffffL, details(psbt(withPrevTx = listOf(true), lockTime = 0xffffffffL)).lockTime)
    }

    @Test
    fun aLockTimeIsABlockHeightOrATimeAndNothingWhenZero() {
        for (locale in listOf(Locale.US, Locale.GERMANY, Locale.forLanguageTag("ar-EG"), Locale.forLanguageTag("hi-IN-u-nu-deva"))) {
            Locale.setDefault(locale)
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kathmandu"))
            assertNull("$locale", lockTimeText(0))
            assertEquals("$locale", "Block 1", lockTimeText(1))
            assertEquals("$locale", "Block 884,123", lockTimeText(884_123))
            assertEquals("$locale", "Block 499,999,999", lockTimeText(499_999_999))
            // From 500,000,000 on it is a time, shown in UTC
            assertEquals("$locale", "1985-11-05 00:53 UTC", lockTimeText(500_000_000))
            assertEquals("$locale", "2027-01-15 08:00 UTC", lockTimeText(1_800_000_000))
            assertEquals("$locale", "2106-02-07 06:28 UTC", lockTimeText(0xffffffffL))
        }
    }
}
