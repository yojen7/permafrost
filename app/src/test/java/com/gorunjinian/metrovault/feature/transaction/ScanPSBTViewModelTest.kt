package com.gorunjinian.metrovault.feature.transaction

import android.app.Application
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.PsbtDetails
import com.gorunjinian.metrovault.data.model.SigningRefusal
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.domain.service.bitcoin.WalletSigningService
import com.gorunjinian.metrovault.domain.service.scan.ScanPayloadClassifier
import com.gorunjinian.metrovault.feature.transaction.ScanPSBTViewModel.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Sign PSBT flow's decisions that need no wallet: how it starts, which scans it refuses, and
 * what a refused signing attempt says.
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

    @Test
    fun aSecondSignWhileSigningStartsNothing() {
        val signing = Stage.Reviewing(
            psbt = "cHNidP8=",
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

    private fun failure(vararg refusals: InputSigningRefusal) = Wallet.PsbtSigningResult.Failure(
        WalletSigningService.SigningError.entries.first(),
        "Refused.",
        refusals.toList()
    )

    @Test
    fun missingPreviousTransactionsPointToSparrowsJadeImport() {
        val missing = failure(InputSigningRefusal.MissingPreviousTransaction(0), InputSigningRefusal.NotThisWallet(1))
        assertTrue(missing.missesPreviousTransactions)
        assertTrue(missing.reviewMessage.startsWith("Refused.\n\n"))
        assertTrue(missing.reviewMessage, "In Sparrow, import this wallet's keystore through the Jade pane" in missing.reviewMessage)
        assertFalse("offers no override", "anyway" in missing.reviewMessage.lowercase())

        for (other in listOf(failure(InputSigningRefusal.NotThisWallet(0)), failure())) {
            assertFalse(other.missesPreviousTransactions)
            assertEquals("Refused.", other.reviewMessage)
        }
    }

    @Test
    fun theReviewSaysTheSameBeforeSign() {
        // The signing gate's refusal, as the review shows it with Sign disabled
        val missing = SigningRefusal.of(listOf(InputSigningRefusal.MissingPreviousTransaction(0), InputSigningRefusal.MissingPreviousTransaction(1)))
        assertEquals(failure(*missing.inputs.toTypedArray()).copy(message = missing.message).reviewMessage, missing.reviewMessage)
        assertTrue(missing.reviewMessage, "In Sparrow, import this wallet's keystore through the Jade pane" in missing.reviewMessage)
        for (other in listOf(SigningRefusal("Refused."), SigningRefusal.of(listOf(InputSigningRefusal.NotThisWallet(0))))) {
            assertEquals(other.message, other.reviewMessage)
        }
    }
}
