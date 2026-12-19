package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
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
        // own: one that came through anyway is an input it declined
        val refusal = InputSigningRefusal.declined(2)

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
    fun aDeclinedInputShowsNoLibraryText() {
        val declined = PsbtSigner.signParsedPsbt(
            Kat06.psbt, walletKey(Kat06.master, isTestnet = true), Kat06.scope,
            signInput = { _, _, index -> Either.Left(UpdateFailure.CannotSignInput(index, "already finalized")) },
        )

        val refusal = (declined as Either.Left).value
        assertEquals(listOf(InputSigningRefusal.declined(0)), refusal.inputs)
        assertEquals("Input #0: Permafrost won't sign this input: it couldn't be checked.", refusal.message)
    }

    @Test
    fun aMissingPreviousTransactionGetsAnActionableMessage() {
        val refusal = InputSigningRefusal.MissingPreviousTransaction(5)

        assertTrue("message should name the input", refusal.message.contains("#5"))
        assertTrue("message should say what to re-export", refusal.message.contains("non-witness UTXO"))
    }
}
