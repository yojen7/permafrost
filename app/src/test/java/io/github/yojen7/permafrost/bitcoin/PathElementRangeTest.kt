package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.data.model.OutputSigningRefusal
import io.github.yojen7.permafrost.data.model.PsbtOutputOwnership
import io.github.yojen7.permafrost.domain.bitcoin.carried.OutputOwnership
import io.github.yojen7.permafrost.domain.bitcoin.carried.addressPath
import io.github.yojen7.permafrost.domain.service.psbt.AddressIndexBound
import io.github.yojen7.permafrost.domain.service.psbt.PsbtOutputClassifier
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two checks that keep an address index in range, whatever the PSBT reader hands them:
 * `addressPath`, `Psbt.verifyOutput`'s path check (0 to 2^31 − 1), and [AddressIndexBound] (0 to
 * 1999). bitcoin-kmp holds no path element below 0 or past 2^32 − 1 ([PathElementFactsTest]), so
 * these are checked on the values themselves.
 */
class PathElementRangeTest {

    private val prefix = Kat06.accountPath.path

    @Test
    fun addressPathTakesAnIndexFrom0To2Pow31Minus1Only() {
        assertEquals(1L to 0L, addressPath(prefix + listOf(1L, 0L), prefix))
        assertEquals(0L to 0x7FFF_FFFFL, addressPath(prefix + listOf(0L, 0x7FFF_FFFFL), prefix))
        for (index in listOf(-1L, Long.MIN_VALUE, 0x8000_0000L, 0xFFFF_FFFFL, 0x1_0000_0000L, Long.MAX_VALUE)) {
            assertNull("index $index", addressPath(prefix + listOf(1L, index), prefix))
        }
    }

    @Test
    fun addressPathTakesTheReceiveAndChangeBranchesBelowTheAccountOnly() {
        for (branch in listOf(-1L, 2L, DeterministicWallet.hardened(1))) {
            assertNull("branch $branch", addressPath(prefix + listOf(branch, 5L), prefix))
        }
        assertNull("one element short", addressPath(prefix + listOf(1L), prefix))
        assertNull("one element long", addressPath(prefix + listOf(1L, 5L, 0L), prefix))
        assertNull("another account", addressPath(KeyPath("m/84'/1'/1'").path + listOf(1L, 5L), prefix))
    }

    @Test
    fun anIndexBelow0IsPastTheLimit() {
        for (index in listOf(-1L, Long.MIN_VALUE)) {
            val ours = OutputOwnership.Ours(1L, index)
            assertTrue("index $index", AddressIndexBound.isPastLimit(ours))
            // So the review flags it, and the gate refuses it
            val ownership = PsbtOutputClassifier.ownership(ours) { null }
            assertEquals(PsbtOutputOwnership.UntrackedIndex(true, index), ownership)
            assertEquals(OutputSigningRefusal.UntrackedIndex(1, true, index), PsbtOutputClassifier.refusal(1, ownership))
        }
    }

    @Test
    fun theLimitIsStill0To1999() {
        assertFalse(AddressIndexBound.isPastLimit(OutputOwnership.Ours(0L, 0L)))
        assertFalse(AddressIndexBound.isPastLimit(OutputOwnership.Ours(1L, 1_999L)))
        assertTrue(AddressIndexBound.isPastLimit(OutputOwnership.Ours(1L, 2_000L)))
        assertTrue(AddressIndexBound.isPastLimit(OutputOwnership.Ours(0L, Long.MAX_VALUE)))
        assertFalse(AddressIndexBound.isPastLimit(OutputOwnership.External))
        assertFalse(AddressIndexBound.isPastLimit(OutputOwnership.Mismatch))
    }
}
