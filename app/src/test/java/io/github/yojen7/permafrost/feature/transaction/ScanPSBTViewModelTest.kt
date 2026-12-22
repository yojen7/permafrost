package io.github.yojen7.permafrost.feature.transaction

import io.github.yojen7.permafrost.bitcoin.Kat06
import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.bitcoin.walletKey
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import io.github.yojen7.permafrost.signer.Signed
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtOutput
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.feature.transaction.ScanPSBTViewModel.Stage
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The Sign PSBT flow's decisions that need no wallet: how it starts, which scans it refuses, how
 * it shows the signing core's review, and what a refused signing attempt says.
 */
class ScanPSBTViewModelTest {

    @get:Rule
    val crashes = CrashRule()

    private val loop = TestLoop(immediate = true)
    private val scope = lazy { Scope(loop) }

    private fun viewModel(
        initial: Stage = Stage.Scanning(),
        sign: (ByteArray, WalletKey) -> Signed = Signer::sign,
    ) = ScanPSBTViewModel({ key }, sign, scope, ScanPSBTViewModel.UiState(initial))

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
            Stage.Scanning(ScanPayloadClassifier.NOT_A_PSBT),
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
            details = reviewDetails(null, feeVerified = false, virtualSize = null),
            outputs = emptyList(),
            signBlockedReason = null,
            isSigning = true,
        )
        val viewModel = viewModel(signing, signNot)

        viewModel.sign()

        loop.runUntil { !scope.value.job.hasChildren }
        assertEquals(signing, viewModel.uiState.value.stage)
    }

    /** A signing that must not start: what it throws fails the test (CrashRule). */
    private val signNot: (ByteArray, WalletKey) -> Signed = { _, _ -> throw AssertionError("a signing started") }

    private val kat06 = Psbt.write(Kat06.psbt).toByteArray()
    private val kat06Signed = java.util.Base64.getDecoder().decode(KatKit.case("kat-06").signedPsbt!!)

    @Test
    fun theBytesReviewedAndSignedAreTheFlowsOwn() {
        val scanned = kat06.copyOf()
        val viewModel = viewModel()
        assertTrue(viewModel.onScan(ScannedPayload.Psbt(scanned)))
        loop.runUntil { viewModel.uiState.value.stage is Stage.Reviewing }

        // Whoever handed them over writes them after the review
        scanned.fill(0)
        viewModel.sign()
        loop.runUntil { !scope.value.job.hasChildren }

        val signed = viewModel.uiState.value.stage
        assertTrue("$signed", signed is Stage.Signed)
        assertArrayEquals(kat06Signed, (signed as Stage.Signed).psbt)
    }

    /** A review of kat-06 whose signing [sign] does, once the test lets it go on. */
    private fun cancelledWhileSigning(sign: () -> Signed): ScanPSBTViewModel {
        val started = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        val review = Stage.Reviewing(kat06, key, twoOutputs, emptyList(), signBlockedReason = null)
        val viewModel = viewModel(review) { _, _ ->
            started.countDown()
            goOn.await()
            sign()
        }
        viewModel.sign()
        assertTrue(started.await(10, TimeUnit.SECONDS))
        viewModel.scanAgain()
        goOn.countDown()
        loop.runUntil { !scope.value.job.hasChildren }
        return viewModel
    }

    @Test
    fun aSigningCancelledMidwayZeroesWhatItSigned() {
        val signed = kat06Signed.copyOf()
        val viewModel = cancelledWhileSigning { Signed.Ok(signed) }
        assertEquals(Stage.Scanning(), viewModel.uiState.value.stage)
        assertTrue(signed.all { it == 0.toByte() })
    }

    @Test
    fun nothingIsShownAfterScanningAgainThoughTheWorkThrowsLate() {
        val viewModel = cancelledWhileSigning { throw IllegalStateException("late") }
        assertEquals(Stage.Scanning(), viewModel.uiState.value.stage)
    }

    @Test
    fun aSignatureThatDidntVerifyKeepsSignOffForThatReview() {
        val unverified = SigningRefusal.of(listOf(InputSigningRefusal.SignatureNotVerified(0)))
        val review = Stage.Reviewing(kat06, key, twoOutputs, emptyList(), signBlockedReason = null)
        val viewModel = viewModel(review) { _, _ -> Signed.Refused(unverified) }

        viewModel.sign()
        loop.runUntil { !scope.value.job.hasChildren }

        val shown = viewModel.uiState.value.stage as Stage.Reviewing
        assertEquals(unverified.reviewMessage, shown.signBlockedReason)
        assertFalse(shown.isSigning)
        // Sign does nothing from here on
        val again = viewModel(shown, signNot)
        again.sign()
        loop.runUntil { !scope.value.job.hasChildren }
        assertEquals(shown, again.uiState.value.stage)
    }

    @Test
    fun anotherRefusalAtSigningLeavesSignOn() {
        // Signed with the key that was reviewed, not with whatever wallet is open now
        val review = Stage.Reviewing(kat06, walletKey(Kat06.master, isTestnet = true), twoOutputs, emptyList(), signBlockedReason = null)
        var signedWith: WalletKey? = null
        val viewModel = viewModel(review) { _, key ->
            signedWith = key
            Signed.Refused(SigningRefusal(WALLET_CHECK_FAILED))
        }

        viewModel.sign()
        loop.runUntil { !scope.value.job.hasChildren }

        assertSame(review.key, signedWith)
        assertEquals(review.copy(error = WALLET_CHECK_FAILED), viewModel.uiState.value.stage)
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

    private val twoOutputs = reviewDetails(
        outputs = listOf(PsbtOutput("tb1qexample0", 1_000), PsbtOutput("tb1qexample1", 2_000)),
        fee = 100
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

        // Sign does nothing on it
        val viewModel = viewModel(review, signNot)
        viewModel.sign()
        loop.runUntil { !scope.value.job.hasChildren }
        assertEquals(review, viewModel.uiState.value.stage)

        // Missing previous transactions say how to get them, before Sign too
        val missing = SigningRefusal.of(listOf(InputSigningRefusal.MissingPreviousTransaction(0), InputSigningRefusal.MissingPreviousTransaction(1)))
        val owners = twoOutputs.outputs.map { PsbtOutputOwnership.External }
        assertEquals(missing.reviewMessage, reviewing(psbt, key, Review.Readable(twoOutputs, owners, missing)).signBlockedReason)
    }
}
