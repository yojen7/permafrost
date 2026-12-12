package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.domain.bitcoin.carried.SignRefusal
import com.gorunjinian.metrovault.domain.bitcoin.carried.isValidEcdsa
import fr.acinq.bitcoin.SigHash
import fr.acinq.bitcoin.psbt.UpdateFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ECDSA sighash allow-list, and the mapping from the signing policy's and the library's
 * failures to the messages a cold-storage user actually reads. Permafrost signs no Taproot input,
 * so BIP-341's list is not pinned here.
 */
class TaprootSighashPolicyTest {

    /**
     * Bitcoin Core's `IsDefinedHashtypeSignature`: strip ANYONECANPAY, the remainder must be in
     * SIGHASH_ALL..SIGHASH_SINGLE. 0x00 is valid for taproot but *not* for ECDSA.
     */
    @Test
    fun ecdsaAcceptsOnlyTheDefinedHashtypes() {
        listOf(0x01, 0x02, 0x03, 0x81, 0x82, 0x83).forEach {
            assertTrue("0x${it.toString(16)} is a defined ECDSA hashtype", SigHash.isValidEcdsa(it))
        }
    }

    @Test
    fun ecdsaRejectsTaprootDefaultAndUndefinedTypes() {
        // 0x00 (taproot-only), 0x80 (bare ANYONECANPAY), 0x41/0x84 (undefined),
        // 0x101 (low byte looks like SIGHASH_ALL but the digest commits to the full 32 bits),
        // and the signed-parse artefacts.
        listOf(0x00, 0x80, 0x41, 0x84, 0x101, 0xFF, -1, Int.MIN_VALUE, Int.MAX_VALUE).forEach {
            assertFalse("0x${it.toUInt().toString(16)} is not a defined ECDSA hashtype", SigHash.isValidEcdsa(it))
        }
    }

    @Test
    fun aTaprootFailureIsNoKindOfItsOwn() {
        // Permafrost signs no Taproot input, so bitcoin-kmp's Taproot failures have no message of their
        // own: one that came through anyway reads as its raw reason
        val refusal = InputSigningRefusal.from(2, UpdateFailure.InvalidWitnessUtxo("missing taproot internal key"))

        assertEquals(2, refusal.inputIndex)
        assertTrue(refusal is InputSigningRefusal.Other)
    }

    @Test
    fun mapsUnsupportedSighashFailureAndShowsTheTypeInHex() {
        val refusal = InputSigningRefusal.from(3, SignRefusal.UnsupportedSighashType(3, 0x41))

        assertEquals(InputSigningRefusal.SighashNotAllowed(3, 0x41), refusal)
        assertTrue("message should show the offending type", refusal.message.contains("0x41"))
    }

    @Test
    fun fallsBackToTheRawReasonForUnrecognisedFailures() {
        val refusal = InputSigningRefusal.from(4, UpdateFailure.CannotSignInput(4, "already finalized"))

        assertTrue(refusal is InputSigningRefusal.Other)
        assertTrue(refusal.message.contains("already finalized"))
    }

    @Test
    fun mapsMissingPreviousTransactionToAnActionableMessage() {
        val refusal = InputSigningRefusal.from(5, SignRefusal.MissingNonWitnessUtxo(5))

        assertTrue(refusal is InputSigningRefusal.MissingPreviousTransaction)
        assertTrue("message should name the input", refusal.message.contains("#5"))
        assertTrue("message should say what to re-export", refusal.message.contains("non-witness UTXO"))
    }

    @Test
    fun mapsDisallowedSighashAndShowsTheTypeInHex() {
        val refusal = InputSigningRefusal.from(6, SignRefusal.SighashTypeNotAllowed(6, SigHash.SIGHASH_NONE))

        assertTrue(refusal is InputSigningRefusal.SighashNotAllowed)
        assertTrue("message should show the offending type", refusal.message.contains("0x2"))
    }

    @Test
    fun failuresTheSigningGateForestallsReadAsTheirRawReason() {
        // The gate refuses every sighash type but SIGHASH_ALL, and every coin not paid to the key
        // it names, before the signing policy is asked; one that came through anyway reads as itself
        assertTrue(
            InputSigningRefusal.from(0, SignRefusal.SighashSingleWithoutMatchingOutput(0))
                is InputSigningRefusal.Other
        )
        assertTrue(
            InputSigningRefusal.from(1, SignRefusal.KeyDoesNotMatchInput(1))
                is InputSigningRefusal.Other
        )
    }
}
