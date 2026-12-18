package io.github.yojen7.permafrost.feature.transaction

import io.github.yojen7.permafrost.bitcoin.Kat06
import io.github.yojen7.permafrost.bitcoin.walletKey
import android.app.Application
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtOutput
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.feature.transaction.ScanPSBTViewModel.Stage
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Sign PSBT flow's decisions that need no wallet: how it starts, which scans it refuses, how
 * it shows the signing core's review, and what a refused signing attempt says.
 */
class ScanPSBTViewModelTest {

    private fun viewModel() = ScanPSBTViewModel(Application())

    private val text = ScanPayloadClassifier.classifyText("hello")

    @Test
    fun itStartsWithTheCamera() {
        assertEquals(Stage.Scanning(), viewModel().uiState.value.stage)
    }

    @Test
    fun aScanThatIsntAPsbtKeepsTheCameraAndSaysWhy() {
        val viewModel = viewModel()

        assertFalse(viewModel.onScan(text))
        assertEquals(
            Stage.Scanning("This QR code doesn't hold a transaction to sign."),
            viewModel.uiState.value.stage
        )

        viewModel.scanAgain()
        assertEquals(Stage.Scanning(), viewModel.uiState.value.stage)
    }

    private val key = walletKey(Kat06.master, isTestnet = true)
    private val psbt = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte())

    @Test
    fun aSecondSignWhileSigningStartsNothing() {
        val signing = Stage.Reviewing(
            psbt = psbt,
            key = key,
            details = PsbtDetails(emptyList(), emptyList(), fee = null, feeVerified = false, virtualSize = null),
            outputs = emptyList(),
            signBlockedReason = null,
            isSigning = true,
        )
        val viewModel = ScanPSBTViewModel(Application(), ScanPSBTViewModel.UiState(signing))

        // Starting a signing needs the main thread and the wallet, and a JVM test has neither: a
        // second one would throw here
        viewModel.sign()

        assertEquals(signing, viewModel.uiState.value.stage)
    }

    @Test
    fun missingPreviousTransactionsPointToSparrowsJadeImport() {
        // The signing gate's refusal, as the review shows it: with Sign disabled, and after Sign
        val missing = SigningRefusal.of(listOf(InputSigningRefusal.MissingPreviousTransaction(0), InputSigningRefusal.MissingPreviousTransaction(1)))
        assertTrue(missing.reviewMessage.startsWith(missing.message + "\n\n"))
        assertTrue(missing.reviewMessage, "In Sparrow, import this wallet's keystore through the Jade pane" in missing.reviewMessage)
        assertFalse("offers no override", "anyway" in missing.reviewMessage.lowercase())

        val mixed = SigningRefusal("Refused.", listOf(InputSigningRefusal.MissingPreviousTransaction(0), InputSigningRefusal.NotThisWallet(1)))
        assertTrue(mixed.reviewMessage.startsWith("Refused.\n\n"))

        for (other in listOf(SigningRefusal("Refused."), SigningRefusal.of(listOf(InputSigningRefusal.NotThisWallet(0))))) {
            assertEquals(other.message, other.reviewMessage)
        }
    }

    private val twoOutputs = PsbtDetails(
        inputs = emptyList(),
        outputs = listOf(PsbtOutput("tb1qexample0", 1_000), PsbtOutput("tb1qexample1", 2_000)),
        fee = 100, feeVerified = true, virtualSize = 141
    )

    @Test
    fun aReviewTheCoreAllowsIsShownOpenWithEachOutputAsTheWalletSaysItIs() {
        val owners = listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.Ours(isChange = true, index = 3))
        val review = reviewing(psbt, key, Review.Readable(twoOutputs, owners, refusal = null))

        assertEquals(null, review.signBlockedReason)
        assertTrue(review.psbt === psbt && review.key === key)
        assertEquals(twoOutputs, review.details)
        assertEquals(twoOutputs.outputs.zip(owners) { output, owner -> OutputWithType.of(output, owner) }, review.outputs)
        assertEquals("CHANGE #3", review.outputs[1].addressLabel)
    }

    @Test
    fun aReviewTheCoreRefusesIsShownWithItsReasonAndSignDoesNothing() {
        val unchecked = Review.Readable(twoOutputs, twoOutputs.outputs.map { PsbtOutputOwnership.External }, SigningRefusal(WALLET_CHECK_FAILED))
        val review = reviewing(psbt, key, unchecked)

        assertEquals(WALLET_CHECK_FAILED, review.signBlockedReason)
        assertFalse(review.signBlockedReason!!, "parse" in review.signBlockedReason!!.lowercase())
        assertFalse(review.signBlockedReason!!, "invalid" in review.signBlockedReason!!.lowercase())
        assertTrue(review.outputs.none { it.isOurAddress })

        // Sign does nothing on it: starting a signing needs the main thread and the wallet, and a
        // JVM test has neither, so it would throw here
        val viewModel = ScanPSBTViewModel(Application(), ScanPSBTViewModel.UiState(review))
        viewModel.sign()
        assertEquals(review, viewModel.uiState.value.stage)

        // Missing previous transactions say how to get them, before Sign too
        val missing = SigningRefusal.of(listOf(InputSigningRefusal.MissingPreviousTransaction(0), InputSigningRefusal.MissingPreviousTransaction(1)))
        val owners = twoOutputs.outputs.map { PsbtOutputOwnership.External }
        assertEquals(missing.reviewMessage, reviewing(psbt, key, Review.Readable(twoOutputs, owners, missing)).signBlockedReason)
    }
}
