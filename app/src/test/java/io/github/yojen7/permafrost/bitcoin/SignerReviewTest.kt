package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtOutput
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.WalletKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `Signer.review` when the wallet can't be asked, or only half asked: its keys wiped as the session
 * ended, between reading the PSBT and checking it. The review then blamed the PSBT ("Failed to
 * parse PSBT...", gate review N-A), or showed outputs that were never checked beside an open Sign
 * button. On KAT kat-06 ([Kat06]) and copies, with keys that answer as each case says.
 */
class SignerReviewTest {

    private fun bytes(psbt: Psbt): ByteArray = Psbt.write(psbt).toByteArray()

    private val kat06 = bytes(Kat06.psbt)
    private val unjudged = listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.External)
    private val judged = listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.Ours(isChange = true, index = 0))
    private val unchecked = SigningRefusal(WALLET_CHECK_FAILED)

    /**
     * kat-06's wallet key. The review borrows the master key twice, for the outputs and then for
     * the gate: [lend] says what each borrowing gets (true: the key; false: nothing, as from a
     * wiped wallet), and [open] what the key answers when asked whether it is open.
     */
    private fun key(open: Boolean = true, lend: (Int) -> Boolean): WalletKey {
        val key = walletKey(Kat06.master, isTestnet = true)
        var borrowed = 0
        return object : WalletKey by key {
            override fun <T> withMaster(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T? =
                if (lend(borrowed++)) key.withMaster(use) else null
            override val isOpen = open
        }
    }

    private fun review(psbt: ByteArray, key: WalletKey) = Signer.review(psbt, key) as Review.Readable

    @Test
    fun anOpenWalletJudgesTheOutputsAndTheGateAllows() {
        val review = review(kat06, key { true })
        assertEquals(judged, review.outputs)
        assertEquals(null, review.refusal)
        assertEquals(2, review.details.outputs.size)
    }

    @Test
    fun aGateWithNoRefusalIsNotBelievedOnceTheOutputsCouldntBeJudged() {
        // No key for the outputs, the key for the gate: the gate passes kat-06
        val review = review(kat06, key { it > 0 })
        assertEquals(unjudged, review.outputs)
        assertEquals(unchecked, review.refusal)
    }

    @Test
    fun whenTheOutputsCantBeJudgedTheReviewShowsTheGatesReason() {
        val review = review(bytes(Kat06.falseChangeClaim()), key { it > 0 })
        assertEquals(unjudged, review.outputs)
        assertEquals(Kat06.gate(Kat06.falseChangeClaim()), review.refusal)
        assertTrue(review.refusal!!.outputs.isNotEmpty())
    }

    @Test
    fun aWalletThatIsGoneByTheEndHasCheckedNothingWhateverWasAnswered() {
        // V-D4. Wiped from the start: no output is the wallet's, and the PSBT is not blamed
        for (psbt in listOf(Kat06.psbt, Kat06.falseChangeClaim())) {
            val review = review(bytes(psbt), key(open = false) { false })
            assertEquals(unjudged, review.outputs)
            assertEquals(unchecked, review.refusal)
        }
        // Gone only after both answers: what was judged is shown, and Sign stays off
        val late = review(kat06, key(open = false) { true })
        assertEquals(judged, late.outputs)
        assertEquals(unchecked, late.refusal)
    }

    @Test
    fun aKeyThatThrowsLeavesTheReviewClosed() {
        val throwing = object : WalletKey by walletKey(Kat06.master, isTestnet = true) {
            override fun <T> withMaster(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T? = error("internal detail")
        }
        val review = review(kat06, throwing)
        assertEquals(unjudged, review.outputs)
        // The signer's own word for a check that failed inside; its text is kept back
        assertEquals(SigningRefusal("Couldn't read this PSBT, so nothing was signed."), review.refusal)
    }

    @Test
    fun anAccountTheCoreHasNoScopeForLeavesTheReviewUnchecked() {
        // The wallet's fault, not the PSBT's
        val legacy = object : WalletKey by walletKey(Kat06.master, isTestnet = true) {
            override val accountPath = KeyPath("m/44'/1'/0'")
        }
        val review = review(kat06, legacy)
        assertEquals(unjudged, review.outputs)
        assertEquals(unchecked, review.refusal)
    }

    @Test
    fun bytesThatHoldNoPsbtAreNotReviewed() {
        val expected = Review.Unreadable(SigningRefusal("Failed to parse PSBT. Invalid format or unsupported transaction type."))
        for (psbt in listOf(ByteArray(0), "hello".toByteArray(), kat06.copyOf(kat06.size - 6))) {
            assertEquals("${psbt.size} bytes", expected, Signer.review(psbt, key { true }))
        }
    }

    @Test
    fun aReviewIsNotBuiltFromFewerOrMoreOwnershipsThanOutputs() {
        // M2: joined by position, a short list would show only the first output without a word
        val twoOutputs = PsbtDetails(
            inputs = emptyList(),
            outputs = listOf(PsbtOutput("tb1qexample0", 1_000), PsbtOutput("tb1qexample1", 2_000)),
            fee = 100, feeVerified = true, virtualSize = 141
        )
        for (owners in listOf(listOf(PsbtOutputOwnership.External), List(3) { PsbtOutputOwnership.External }, emptyList())) {
            val thrown = runCatching { Review.Readable(twoOutputs, owners, refusal = null) }.exceptionOrNull()
            assertTrue("${owners.size} ownerships: $thrown", thrown is IllegalArgumentException)
        }
        assertEquals(2, Review.Readable(twoOutputs, List(2) { PsbtOutputOwnership.External }, refusal = null).outputs.size)
    }
}
