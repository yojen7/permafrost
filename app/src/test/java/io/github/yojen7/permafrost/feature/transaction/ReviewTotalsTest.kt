package io.github.yojen7.permafrost.feature.transaction

import io.github.yojen7.permafrost.core.ui.ResStrings
import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtOutput
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import io.github.yojen7.permafrost.feature.transaction.components.isSelfSend
import io.github.yojen7.permafrost.feature.transaction.components.reviewSummary
import io.github.yojen7.permafrost.feature.transaction.components.sendingTotal
import io.github.yojen7.permafrost.btc.Satoshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

internal fun reviewDetails(
    fee: Long?,
    outputs: List<PsbtOutput> = emptyList(),
    feeVerified: Boolean = true,
    amountsInRange: Boolean = true,
    virtualSize: Int? = 141,
) = PsbtDetails(emptyList(), outputs, fee, feeVerified, amountsInRange, virtualSize)

/** The review's "You send" and its self-send reassurance, worked out from the PSBT's details. */
class ReviewTotalsTest {

    private val maxMoney = Satoshi.MAX_MONEY.sat

    private fun output(value: Long, ownership: PsbtOutputOwnership) =
        OutputWithType(PsbtOutput("bc1q-placeholder", value), ownership)

    @Test
    fun sendingIsWhatLeavesTheWallet() {
        val outputs = listOf(
            output(30_000, PsbtOutputOwnership.External),
            output(19_800, PsbtOutputOwnership.Ours(isChange = true, index = 0)),
            output(5_000, PsbtOutputOwnership.ClaimMismatch),
        )

        assertEquals(35_000L, sendingTotal(reviewDetails(200, outputs.map { it.output }), outputs))
    }

    @Test
    fun outOfRangeAmountsShowNoSendingEvenWhenThePaymentsAreSmall() {
        // Our own outputs overflow, or the inputs' declared amounts do: the payments alone are an
        // ordinary 30,000 sat, but beside an impossible transaction they would look normal
        val ownOverflow = listOf(
            output(30_000, PsbtOutputOwnership.External),
            output(maxMoney, PsbtOutputOwnership.Ours(isChange = true, index = 0)),
            output(maxMoney, PsbtOutputOwnership.Ours(isChange = true, index = 0)),
        )
        assertNull(sendingTotal(reviewDetails(null, ownOverflow.map { it.output }, amountsInRange = false), ownOverflow))

        val payment = listOf(output(30_000, PsbtOutputOwnership.External))
        assertNull(sendingTotal(reviewDetails(null, payment.map { it.output }, amountsInRange = false), payment))
    }

    @Test
    fun paymentsPastTwentyOneMillionBtcAreNotWrapped() {
        val outputs = List(3) { output(maxMoney, PsbtOutputOwnership.External) }

        assertNull(sendingTotal(reviewDetails(null, outputs.map { it.output }), outputs))
    }

    @Test
    fun aSelfSendPaysAVerifiedFee() {
        val outputs = listOf(output(49_800, PsbtOutputOwnership.Ours(isChange = false, index = 0)))
        val selfSend = reviewDetails(200, outputs.map { it.output })

        assertTrue(isSelfSend(selfSend, sendingTotal(selfSend, outputs)))
        assertFalse("an unverified fee is what to check", isSelfSend(selfSend.copy(feeVerified = false), 0))
        assertFalse("an unknown fee", isSelfSend(selfSend.copy(fee = null, feeVerified = false), 0))
        assertFalse("something is sent", isSelfSend(selfSend, 30_000))
        assertFalse("out of range", isSelfSend(selfSend, null))
    }

    @Test
    fun aRefusedReviewNeverSaysTheCoinsStayYours() {
        // Every output pays this wallet, but the review is refused: an input may not be this wallet's
        val outputs = listOf(output(49_800, PsbtOutputOwnership.Ours(isChange = false, index = 0)))
        val selfSend = reviewDetails(200, outputs.map { it.output })

        assertEquals(49_800L, reviewSummary(selfSend, outputs, refused = false).moving)
        assertNull(reviewSummary(selfSend, outputs, refused = true).moving)
    }

    @Test
    fun coinsOnlyMoveWhenEveryOutputIsTheAccountsOwn() {
        val own = listOf(
            output(30_000, PsbtOutputOwnership.Ours(isChange = false, index = 0)),
            output(19_800, PsbtOutputOwnership.Ours(isChange = true, index = 0)),
        )
        fun moving(outputs: List<OutputWithType>) = reviewSummary(reviewDetails(200, outputs.map { it.output }), outputs, refused = false).moving

        assertEquals(49_800L, moving(own))
        assertNull("a payment", moving(own + output(1, PsbtOutputOwnership.External)))
        assertNull("nothing sent, but to someone else", moving(own + output(0, PsbtOutputOwnership.External)))
    }

    @Test
    fun onlyAnOutputWithNoBadgeIsAPayment() {
        val outputs = listOf(
            output(1, PsbtOutputOwnership.External),
            output(2, PsbtOutputOwnership.Ours(isChange = true, index = 7)),
            output(3, PsbtOutputOwnership.Ours(isChange = false, index = 0)),
            output(4, PsbtOutputOwnership.ClaimMismatch),
            output(5, PsbtOutputOwnership.UntrackedIndex(isChange = true, index = 2_000)),
        )
        val summary = reviewSummary(reviewDetails(200, outputs.map { it.output }), outputs, refused = false)

        assertEquals(listOf(null, "CHANGE #7", "RECEIVE #0", "NOT YOURS", "CHANGE #2,000"), summary.badges.map { it?.text })
        assertEquals(listOf(outputs[0]), summary.payments(outputs))
    }

    @Test
    fun thePaymentsShownAddUpToWhatIsSent() {
        val outputs = listOf(
            output(30_000, PsbtOutputOwnership.External),
            output(19_800, PsbtOutputOwnership.Ours(isChange = true, index = 0)),
            output(0, PsbtOutputOwnership.External),
            output(5_000, PsbtOutputOwnership.External),
        )
        val summary = reviewSummary(reviewDetails(200, outputs.map { it.output }), outputs, refused = false)

        assertEquals(listOf(30_000L, 0L, 5_000L), summary.payments(outputs).map { it.output.value })
        assertEquals(summary.sending, summary.payments(outputs).sumOf { it.output.value })
    }

    @Test
    fun anOutputsNumberReadsAsInTheReasonThatNamesIt() {
        val reason = OutputSigningRefusal.ClaimMismatch(1_200).message
        val number = String.format(Locale.US, ResStrings["review_output"], 1_200)
        assertTrue(reason, reason.startsWith("$number: "))
    }

    @Test
    fun aMessageSigningRequestIsNoSelfSend() {
        // A BIP-322 to_sign: a 0-sat input and a 0-sat OP_RETURN output, so nothing is sent and the
        // fee is a verified 0. Only the fee leaving the wallet would be a false reassurance
        val outputs = listOf(output(0, PsbtOutputOwnership.External))
        val request = reviewDetails(0, outputs.map { it.output })

        assertEquals(0L, sendingTotal(request, outputs))
        assertFalse(isSelfSend(request, sendingTotal(request, outputs)))
    }
}
