package com.gorunjinian.metrovault.data.model

import com.gorunjinian.metrovault.bitcoin.Kat06
import com.gorunjinian.metrovault.domain.service.psbt.PsbtOutputClassifier
import com.gorunjinian.metrovault.domain.service.bitcoin.AddressCheckResult
import com.gorunjinian.metrovault.domain.bitcoin.carried.OutputOwnership
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [OutputSigningRefusal.describe] names the outputs that stop signing as [InputSigningRefusal]
 * names inputs, and the signing gate's refusal carries them; an output stops signing exactly when
 * the review flags it ([PsbtOutputClassifier.refusal] of the review's [PsbtOutputClassifier.ownership]).
 */
class OutputSigningRefusalDescribeTest {

    @Test
    fun outputsAreNamedAsInputsAre() {
        assertTrue(OutputSigningRefusal.describe(listOf(OutputSigningRefusal.ClaimMismatch(2))).startsWith("Output #2: The PSBT"))
        val three = OutputSigningRefusal.describe((0..2).map { OutputSigningRefusal.ClaimMismatch(it) })
        assertTrue(three, three.startsWith("Outputs #0 to #2: The PSBT marks these outputs"))
        assertEquals("one paragraph expected:\n$three", 1, three.split("\n\n").size)
        assertTrue(OutputSigningRefusal.describe(listOf(0, 2).map { OutputSigningRefusal.ClaimMismatch(it) }).startsWith("Outputs #0 and #2: "))
    }

    @Test
    fun theGatesRefusalCarriesTheOutput() {
        val refusal = Kat06.gate(Kat06.falseChangeClaim())!!
        assertEquals(listOf(OutputSigningRefusal.ClaimMismatch(1)), refusal.outputs)
        assertEquals(emptyList<InputSigningRefusal>(), refusal.inputs)
        assertEquals(SigningRefusal.ofOutputs(refusal.outputs), refusal)
    }

    @Test
    fun anOutputStopsSigningExactlyWhenTheReviewFlagsIt() {
        val notFound = AddressCheckResult(false, null, null, null)
        val found = AddressCheckResult(true, "m/84'/1'/0'/1/5", 5, true)
        for (proof in listOf(null, OutputOwnership.External, OutputOwnership.Mismatch, OutputOwnership.Ours(1, 5), OutputOwnership.Ours(0, 3))) {
            for (scan in listOf(notFound, found, null)) {
                val ownership = PsbtOutputClassifier.ownership(proof) { scan }
                val refusal = PsbtOutputClassifier.refusal(4, ownership)
                if (ownership == PsbtOutputOwnership.ClaimMismatch) {
                    assertEquals("$proof $scan", OutputSigningRefusal.ClaimMismatch(4), refusal)
                } else {
                    assertNull("$proof $scan", refusal)
                }
            }
        }
    }
}
