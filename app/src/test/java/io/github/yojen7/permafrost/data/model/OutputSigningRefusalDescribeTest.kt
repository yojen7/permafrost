package io.github.yojen7.permafrost.data.model

import io.github.yojen7.permafrost.bitcoin.Kat06
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.internal.PsbtOutputClassifier
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressCheckResult
import io.github.yojen7.permafrost.domain.bitcoin.carried.OutputOwnership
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
    fun untrackedOutputsAreGroupedWhateverTheirIndex() {
        val text = OutputSigningRefusal.describe(
            listOf(OutputSigningRefusal.UntrackedIndex(0, isChange = true, index = 2_000), OutputSigningRefusal.UntrackedIndex(1, isChange = false, index = 7_000))
        )
        assertTrue(text, text.startsWith("Outputs #0 and #1: These outputs pay this wallet at addresses such as change address #2000. "))
        assertEquals("one paragraph expected:\n$text", 1, text.split("\n\n").size)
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
        val proofs = listOf(
            null, OutputOwnership.External, OutputOwnership.Mismatch, OutputOwnership.Ours(1, 5), OutputOwnership.Ours(0, 3),
            OutputOwnership.Ours(1, 1_999), OutputOwnership.Ours(1, 2_000), OutputOwnership.Ours(0, 2_000),
        )
        for (proof in proofs) {
            for (scan in listOf(notFound, found, null)) {
                val ownership = PsbtOutputClassifier.ownership(proof) { scan }
                val refusal = PsbtOutputClassifier.refusal(4, ownership)
                when (ownership) {
                    PsbtOutputOwnership.ClaimMismatch ->
                        assertEquals("$proof $scan", OutputSigningRefusal.ClaimMismatch(4), refusal)
                    is PsbtOutputOwnership.UntrackedIndex ->
                        assertEquals("$proof $scan", OutputSigningRefusal.UntrackedIndex(4, ownership.isChange, ownership.index), refusal)
                    else -> assertNull("$proof $scan", refusal)
                }
            }
        }
    }
}
