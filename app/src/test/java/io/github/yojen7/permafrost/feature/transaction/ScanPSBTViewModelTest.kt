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
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.signer.internal.WalletSigningService
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.feature.transaction.ScanPSBTViewModel.Stage
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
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

    private val key = walletKey(Kat06.master, isTestnet = true)

    @Test
    fun aSecondSignWhileSigningStartsNothing() {
        val signing = Stage.Reviewing(
            psbt = "cHNidP8=",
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

    // Gate review N-A: the wallet's answers can throw (its keys wiped as the session ended, between
    // reading the PSBT and checking it). The review then blamed the PSBT: "Failed to parse PSBT…"

    private val twoOutputs = PsbtDetails(
        inputs = emptyList(),
        outputs = listOf(PsbtOutput("tb1qexample0", 1_000), PsbtOutput("tb1qexample1", 2_000)),
        fee = 100, feeVerified = true, virtualSize = 141
    )

    private val wiped: () -> Nothing = { throw IllegalStateException("WalletState has been wiped") }

    @Test
    fun whenTheOutputsCantBeJudgedTheReviewShowsTheGatesReason() {
        val review = reviewOf("cHNidP8=", key, twoOutputs, ownership = wiped, refusal = { SigningRefusal("Refused by the gate.") })

        assertEquals("Refused by the gate.", review.signBlockedReason)
        assertEquals(twoOutputs, review.details)
        // No output is shown as the wallet's own
        assertEquals(twoOutputs.outputs.map { OutputWithType.of(it, PsbtOutputOwnership.External) }, review.outputs)
    }

    @Test
    fun whenTheWalletCantBeAskedAtAllSignIsOffAndThePsbtIsNotBlamed() {
        val review = reviewOf("cHNidP8=", key, twoOutputs, ownership = wiped, refusal = wiped)

        assertEquals(WALLET_CHECK_FAILED, review.signBlockedReason)
        assertFalse(review.signBlockedReason!!, "parse" in review.signBlockedReason!!.lowercase())
        assertFalse(review.signBlockedReason!!, "invalid" in review.signBlockedReason!!.lowercase())
        assertTrue(review.outputs.none { it.isOurAddress })

        // Sign does nothing on it: starting a signing needs the main thread and the wallet, and a
        // JVM test has neither, so it would throw here
        val viewModel = ScanPSBTViewModel(Application(), ScanPSBTViewModel.UiState(review))
        viewModel.sign()
        assertEquals(review, viewModel.uiState.value.stage)
    }

    @Test
    fun aGateWithNoRefusalIsNotBelievedOnceTheOutputsCouldntBeJudged() {
        val review = reviewOf("cHNidP8=", key, twoOutputs, ownership = wiped, refusal = { null })
        assertEquals(WALLET_CHECK_FAILED, review.signBlockedReason)

        // The gate alone throwing closes it as well
        val judged = { listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.Ours(isChange = true, index = 3)) }
        assertEquals(WALLET_CHECK_FAILED, reviewOf("cHNidP8=", key, twoOutputs, judged, wiped).signBlockedReason)
    }

    @Test
    fun withoutTheWalletsKeysTheReviewIsUncheckedEvenIfTheGateDoesNotRefuse() {
        // V-D4: no ownerships at all (the key is wiped) is an unchecked review, as a throw is
        val review = reviewOf("cHNidP8=", key, twoOutputs, ownership = { null }, refusal = { null })
        assertEquals(WALLET_CHECK_FAILED, review.signBlockedReason)
        assertTrue(review.outputs.none { it.isOurAddress })
    }

    @Test
    fun aReviewIsNotBuiltFromFewerOrMoreOwnershipsThanOutputs() {
        // M2: zip would show only the first output, or drop an ownership, without a word
        for (owners in listOf(listOf(PsbtOutputOwnership.External), List(3) { PsbtOutputOwnership.External }, emptyList())) {
            val thrown = runCatching { reviewOf("cHNidP8=", key, twoOutputs, ownership = { owners }, refusal = { null }) }.exceptionOrNull()
            assertTrue("${owners.size} ownerships: $thrown", thrown is IllegalArgumentException)
        }
    }

    @Test
    fun aReviewThatBothAnswersAllowIsOpenAsBefore() {
        val owners = listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.Ours(isChange = true, index = 3))
        val review = reviewOf("cHNidP8=", key, twoOutputs, ownership = { owners }, refusal = { null })

        assertEquals(null, review.signBlockedReason)
        assertEquals(twoOutputs.outputs.zip(owners) { output, owner -> OutputWithType.of(output, owner) }, review.outputs)
        assertEquals("CHANGE #3", review.outputs[1].addressLabel)

        // No keys to ask (no wallet open): nothing is the wallet's own, and the gate's reason shows
        val closed = reviewOf("cHNidP8=", key, twoOutputs, ownership = { null }, refusal = { SigningRefusal("No wallet.") })
        assertEquals("No wallet.", closed.signBlockedReason)
        assertTrue(closed.outputs.none { it.isOurAddress })
    }
}
