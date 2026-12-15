package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.data.model.InputSigningRefusal
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The messages a cold-storage user reads for a refused input, and the mapping from bitcoin-kmp's
 * failures to them. Permafrost signs no Taproot input, so BIP-341's sighash list is not pinned
 * here; the ECDSA one, SIGHASH_ALL only, is the signing policy's (`SignPolicyTest`).
 */
class TaprootSighashPolicyTest {

    @Test
    fun aTaprootFailureIsNoKindOfItsOwn() {
        // Permafrost signs no Taproot input, so bitcoin-kmp's Taproot failures have no message of their
        // own: one that came through anyway reads as its raw reason
        val refusal = InputSigningRefusal.from(2, UpdateFailure.InvalidWitnessUtxo("missing taproot internal key"))

        assertEquals(2, refusal.inputIndex)
        assertTrue(refusal is InputSigningRefusal.Other)
    }

    @Test
    fun aSighashRefusalShowsTheTypeInHex() {
        assertTrue("message should show the offending type", InputSigningRefusal.SighashNotAllowed(3, 0x41).message.contains("0x41"))
        assertTrue(InputSigningRefusal.SighashNotAllowed(6, SigHash.SIGHASH_NONE).message.contains("0x2"))
        // Unsigned: PSBT_IN_SIGHASH_TYPE is parsed as a signed Int
        assertTrue(InputSigningRefusal.SighashNotAllowed(1, -1).message.contains("0xffffffff"))
    }

    @Test
    fun fallsBackToTheRawReasonForUnrecognisedFailures() {
        val refusal = InputSigningRefusal.from(4, UpdateFailure.CannotSignInput(4, "already finalized"))

        assertTrue(refusal is InputSigningRefusal.Other)
        assertTrue(refusal.message.contains("already finalized"))
    }

    @Test
    fun aMissingPreviousTransactionGetsAnActionableMessage() {
        val refusal = InputSigningRefusal.MissingPreviousTransaction(5)

        assertTrue("message should name the input", refusal.message.contains("#5"))
        assertTrue("message should say what to re-export", refusal.message.contains("non-witness UTXO"))
    }
}
