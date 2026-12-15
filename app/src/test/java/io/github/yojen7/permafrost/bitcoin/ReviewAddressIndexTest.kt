package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.data.model.PsbtOutput
import io.github.yojen7.permafrost.data.model.PsbtOutputOwnership
import io.github.yojen7.permafrost.domain.service.psbt.PsbtAnalyzer
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import io.github.yojen7.permafrost.feature.transaction.components.isSelfSend
import io.github.yojen7.permafrost.feature.transaction.components.sendingTotal
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every output of this wallet shows the index of the address it pays on the review: "CHANGE #57",
 * "RECEIVE #3". The index is the one `Psbt.verifyOutput` proves from the output's derivation entry,
 * or, for an output that has none, the one the gap scan finds.
 */
class ReviewAddressIndexTest {

    @Test
    fun kat06ShowsItsChangeAsChange0() {
        val rows = Kat06.review(Kat06.psbt)

        assertNull("the payment pays no address of this wallet", rows[0].addressLabel)
        assertEquals("CHANGE #0", rows[1].addressLabel)
        assertEquals(0L, rows[1].addressIndex)
    }

    @Test
    fun theProvenIndexReachesTheReview() {
        assertEquals("CHANGE #57", Kat06.review(Kat06.changeAt(1, 57))[1].addressLabel)
        assertEquals("RECEIVE #3", Kat06.review(Kat06.changeAt(0, 3))[1].addressLabel)
    }

    @Test
    fun anOutputWithoutAnEntryShowsTheIndexTheScanFinds() {
        // Coordinators leave entries off outputs they don't know as the wallet's; the scan places it
        val rows = Kat06.review(Kat06.changeAt(1, 57, declared = false))

        assertEquals(true, rows[1].isOurAddress)
        assertEquals(57L, rows[1].addressIndex)
        assertEquals("CHANGE #57", rows[1].addressLabel)
        assertEquals("RECEIVE #1999", Kat06.review(Kat06.changeAt(0, 1999, declared = false))[1].addressLabel)
    }

    @Test
    fun aHundredPaymentsBesideOutputsOfThisWallet() {
        // A payout: 100 payments to other people's addresses, none of which the scan can place,
        // and three outputs of this wallet, two without an entry. The scan looks for all of them
        // at once, so 100 payments cost one pass over the wallet's addresses, not 100
        val payments = (1..100).map { Script.pay2wpkh(DeterministicWallet.generate(ByteArray(32) { _ -> it.toByte() }).publicKey) }
        val receive3 = Script.pay2wpkh(Kat06.key(0, 3))
        val change57 = Script.pay2wpkh(Kat06.key(1, 57))
        val base = Kat06.changeAt(1, 1_999)
        val tx = base.global.tx
        val extra = (payments + listOf(receive3, change57)).map { TxOut(Satoshi(1), it) }
        val bare = Output.WitnessOutput(null, null, emptyMap(), null, emptyMap(), emptyList())
        val psbt = Psbt(
            base.global.copy(tx = tx.copy(txOut = tx.txOut + extra)),
            base.inputs,
            base.outputs + List(extra.size) { bare },
        )

        val started = System.nanoTime()
        val rows = Kat06.review(psbt)
        println("L-4: review of ${rows.size} outputs, 100 of them payments, in ${(System.nanoTime() - started) / 1_000_000} ms")

        assertEquals(104, rows.size)
        assertNull(rows[0].addressLabel)
        assertEquals("CHANGE #1999", rows[1].addressLabel)
        for (row in rows.subList(2, 102)) assertNull(row.addressLabel)
        assertEquals("RECEIVE #3", rows[102].addressLabel)
        assertEquals("CHANGE #57", rows[103].addressLabel)
    }

    @Test
    fun aReceiveAddressOfThisWalletIsAPaymentToSelfNotChange() {
        // kat-06 with its payment (output #0) sent to this wallet's receive address 0/5 instead,
        // its change still at 1/0: a self-transfer. Proven by the output's entry, and placed by the
        // scan when the coordinator wrote none (signer survey B7)
        val receive5 = Kat06.key(0, 5)
        for (claims in listOf(Kat06.claim(receive5, 0, 5), emptyMap())) {
            val toSelf = Kat06.withOutput(0, Script.pay2wpkh(receive5), claims)
            val rows = Kat06.review(toSelf)
            val declared = claims.isNotEmpty()

            assertEquals("declared=$declared", "RECEIVE #5", rows[0].addressLabel)
            assertTrue("declared=$declared", rows[0].isOurAddress)
            assertEquals("never shown as change; declared=$declared", false, rows[0].isChangeAddress)
            assertFalse(rows[0].claimMismatch || rows[0].untrackedIndex)
            assertEquals("CHANGE #0", rows[1].addressLabel)

            // Nothing is counted as sent, and the review says only the fee leaves the wallet
            val details = PsbtAnalyzer.getPsbtDetails(toSelf, isTestnet = true)!!
            val sending = sendingTotal(details, rows)
            assertEquals(0L, sending)
            assertTrue(isSelfSend(details, sending))
            assertEquals(141L, details.fee)
            assertNull("the gate signs it as before", Kat06.gate(toSelf))
        }
    }

    @Test
    fun onlyOutputsOfThisWalletHaveALabel() {
        val output = PsbtOutput("tb1q-placeholder", 1_000)
        assertEquals("CHANGE #57", OutputWithType.of(output, PsbtOutputOwnership.Ours(isChange = true, index = 57)).addressLabel)
        assertEquals("RECEIVE #3", OutputWithType.of(output, PsbtOutputOwnership.Ours(isChange = false, index = 3)).addressLabel)
        assertNull(OutputWithType.of(output, PsbtOutputOwnership.External).addressLabel)
        assertNull(OutputWithType.of(output, PsbtOutputOwnership.ClaimMismatch).addressLabel)
    }
}
