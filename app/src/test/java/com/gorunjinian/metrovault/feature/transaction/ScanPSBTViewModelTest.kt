package com.gorunjinian.metrovault.feature.transaction

import android.app.Application
import com.gorunjinian.metrovault.core.qr.OutputFormat
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.domain.service.bitcoin.WalletSigningService
import com.gorunjinian.metrovault.domain.service.scan.CompletedScan
import com.gorunjinian.metrovault.domain.service.scan.ScannedPayload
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

    private val text = CompletedScan(ScannedPayload.Text("hello"), "hello")

    @Test
    fun withoutAHandedScanItOpensTheCamera() {
        val viewModel = viewModel()
        assertEquals(Stage.Starting, viewModel.uiState.value.stage)

        viewModel.begin(null)
        assertEquals(Stage.Scanning(), viewModel.uiState.value.stage)
    }

    @Test
    fun aScanThatIsntAPsbtKeepsTheCameraAndSaysWhy() {
        val viewModel = viewModel()
        viewModel.begin(null)

        assertFalse(viewModel.onScan(text))
        assertEquals(
            Stage.Scanning("This QR code holds plain text, not a transaction to sign."),
            viewModel.uiState.value.stage
        )

        viewModel.scanAgain()
        assertEquals(Stage.Scanning(), viewModel.uiState.value.stage)
    }

    @Test
    fun aMessageSigningPsbtPointsToSignMessage() {
        // The review has no place for the message, so signing here would sign it unseen
        val messagePsbt = ScannedPayload.MessagePsbt("cHNidP8BAAoCAAAAAAAAAAAAAA==", OutputFormat.UR_LEGACY, emptySet())
        val viewModel = viewModel()
        viewModel.begin(null)

        assertFalse(viewModel.onScan(CompletedScan(messagePsbt, null)))
        assertEquals(
            Stage.Scanning(
                "This QR code holds a message-signing request, not a transaction to sign. " +
                    "Sign it from Sign/Verify Message, which shows you the message first."
            ),
            viewModel.uiState.value.stage
        )
    }

    @Test
    fun onlyTheFirstStartCounts() {
        val viewModel = viewModel()
        viewModel.begin(null)
        // The screen starting again (it was recomposed) must not replay a scan
        viewModel.begin(text)
        assertEquals(Stage.Scanning(), viewModel.uiState.value.stage)
    }

    @Test
    fun aHandedScanThatIsntAPsbtOpensTheCameraWithTheReason() {
        val viewModel = viewModel()
        viewModel.begin(text)
        assertEquals(
            Stage.Scanning("This QR code holds plain text, not a transaction to sign."),
            viewModel.uiState.value.stage
        )
    }

    private fun failure(vararg refusals: InputSigningRefusal) = Wallet.PsbtSigningResult.Failure(
        WalletSigningService.SigningError.entries.first(),
        "Refused.",
        refusals.toList()
    )

    @Test
    fun missingPreviousTransactionsPointToSparrowsKruxImport() {
        val missing = failure(InputSigningRefusal.MissingPreviousTransaction(0), InputSigningRefusal.KeyMismatch(1))
        assertTrue(missing.missesPreviousTransactions)
        assertTrue(missing.reviewMessage.startsWith("Refused.\n\n"))
        assertTrue(missing.reviewMessage, "In Sparrow, import this wallet's keystore through the Krux pane" in missing.reviewMessage)
        assertFalse("offers no override", "anyway" in missing.reviewMessage.lowercase())

        for (other in listOf(failure(InputSigningRefusal.KeyMismatch(0)), failure())) {
            assertFalse(other.missesPreviousTransactions)
            assertEquals("Refused.", other.reviewMessage)
        }
    }
}
