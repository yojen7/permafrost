package io.github.yojen7.permafrost.feature.transaction

import io.github.yojen7.permafrost.bitcoin.Kat06
import io.github.yojen7.permafrost.bitcoin.walletKey
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.MESSAGE_SIGNING_REFUSAL
import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.WalletKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a refusal's page says ([reason]), and which part of it is large ([firstSentenceEnd]). */
class RefusalReasonTest {

    private val outputs = listOf(
        OutputSigningRefusal.ClaimMismatch(1),
        OutputSigningRefusal.UntrackedIndex(1, isChange = true, index = 2_000),
        OutputSigningRefusal.TaprootWrongLength(1, 20),
        OutputSigningRefusal.TaprootInvalidKey(1),
        OutputSigningRefusal.FutureSegwitVersion(1, 2),
        OutputSigningRefusal.SegwitWrongLength(1, 30),
        OutputSigningRefusal.AddressLookalike(1),
        OutputSigningRefusal.DataOutput(1),
        OutputSigningRefusal.NoAddress(1),
    )
    private val inputs = listOf(
        InputSigningRefusal.NotThisWallet(1),
        InputSigningRefusal.SeveralKeys(1),
        InputSigningRefusal.KeyMismatch(1, "m/84'/0'/0'/0/5"),
        InputSigningRefusal.OutsideWallet(1, "m/84'/0'/1'/0/5", "m/84'/0'/0'"),
        InputSigningRefusal.AlreadyFinalized(1),
        InputSigningRefusal.TaprootFields(1),
        InputSigningRefusal.SighashNotAllowed(1, -1),
        InputSigningRefusal.SignatureNotVerified(1),
        InputSigningRefusal.declined(1),
    )

    @Test
    fun `the one output or input it is about is named by the page, not again in the reason`() {
        for (output in outputs) assertEquals(output.detail, SigningRefusal.ofOutputs(listOf(output)).reason)
        for (input in inputs) assertEquals(input.detail, SigningRefusal.of(listOf(input)).reason)
    }

    @Test
    fun `several, or none, keep the whole message, which names them`() {
        val two = SigningRefusal.ofOutputs(outputs.take(1) + OutputSigningRefusal.NoAddress(2))
        assertEquals(two.message, two.reason)
        assertTrue(two.reason, "Output #1: " in two.reason && "Output #2: " in two.reason)
        for (refusal in listOf(SigningRefusal.of(inputs.take(1) + InputSigningRefusal.NotThisWallet(2)), SigningRefusal(WALLET_CHECK_FAILED))) {
            assertEquals(refusal.message, refusal.reason)
        }
    }

    @Test
    fun `a missing previous transaction always says how to get it`() {
        val one = SigningRefusal.of(listOf(InputSigningRefusal.MissingPreviousTransaction(1)))
        assertEquals(one.reviewMessage, one.reason)
        assertTrue(one.reason, "Jade pane" in one.reason)
    }

    @Test
    fun `a coin of another account says which account to switch to`() {
        // kat-06's one coin is account 0's
        val account1 = object : WalletKey by walletKey(Kat06.master, isTestnet = true) {
            override val accountPath = KeyPath("m/84'/1'/1'")
        }
        val refusal = (Signer.review(Psbt.write(Kat06.psbt).toByteArray(), account1) as Review.Readable).refusal!!
        assertEquals(1, refusal.inputs.size)
        assertEquals("This coin belongs to account 0. Switch to account 0, then scan again.", refusal.reason)
    }

    @Test
    fun `the first sentence ends at its own period`() {
        val reasons = outputs.map { it.detail } + inputs.map { it.detail } + MESSAGE_SIGNING_REFUSAL + WALLET_CHECK_FAILED
        for (reason in reasons) {
            val end = firstSentenceEnd(reason)
            assertEquals(reason, '.', reason[end - 1])
            // The whole of it, or another sentence follows
            assertTrue(reason, end == reason.length || reason[end] == ' ' && reason[end + 1].isUpperCase())
        }
        assertEquals("One sentence without a period", 3, firstSentenceEnd("one"))
        assertEquals("A paragraph's end", 4, firstSentenceEnd("One.\n\nTwo."))
    }
}
