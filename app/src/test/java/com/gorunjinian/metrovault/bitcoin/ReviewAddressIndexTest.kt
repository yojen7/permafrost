package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.data.model.PsbtOutput
import com.gorunjinian.metrovault.data.model.PsbtOutputOwnership
import com.gorunjinian.metrovault.feature.transaction.components.OutputWithType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun onlyOutputsOfThisWalletHaveALabel() {
        val output = PsbtOutput("tb1q-placeholder", 1_000)
        assertEquals("CHANGE #57", OutputWithType.of(output, PsbtOutputOwnership.Ours(isChange = true, index = 57)).addressLabel)
        assertEquals("RECEIVE #3", OutputWithType.of(output, PsbtOutputOwnership.Ours(isChange = false, index = 3)).addressLabel)
        assertNull(OutputWithType.of(output, PsbtOutputOwnership.External).addressLabel)
        assertNull(OutputWithType.of(output, PsbtOutputOwnership.ClaimMismatch).addressLabel)
    }
}
