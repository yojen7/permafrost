package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.internal.OutputOwnership
import io.github.yojen7.permafrost.signer.internal.verifyOutput
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A path element of a derivation entry is an unsigned 32-bit number (BIP-174). An output entry
 * naming this seed's key at m/84'/1'/0'/1/0xFFFFFFFF, the largest element there is, written to
 * bytes and read back by bitcoin-kmp, as a coordinator's PSBT is: what the library makes of the
 * element, what `Psbt.verifyOutput` then says, and that the PSBT is refused. Each fact is printed
 * as well as checked ("L-1 fact: ..."), for the record. On a copy of KAT kat-06 ([Kat06]).
 */
class PathElementFactsTest {

    private val falseClaim =
        "Output #1: The PSBT marks this output as this wallet's, but it doesn't pay this wallet: someone " +
            "may be trying to pass off their address as your change. Don't use this transaction, and " +
            "check the computer that made it."

    private val largest = 0xFFFFFFFFL
    private val path = Kat06.accountPath.append(listOf(1L, largest))

    /** The key the element names as BIP-32 reads it: the hardened child 2^31 − 1, which only a private key derives. */
    private val key = Kat06.master.derivePrivateKey(path).publicKey

    /** kat-06 whose change pays that key, declared at that path under this seed's fingerprint, written and read back. */
    private val psbt: Psbt = run {
        val written = Psbt.write(Kat06.withOutput(1, Script.pay2wpkh(key), mapOf(key to KeyPathWithMaster(Kat06.fingerprint, path))))
        assertTrue(
            "the element is the bytes ff ff ff ff, after branch 1",
            written.toHex().contains("01000000ffffffff")
        )
        (Psbt.read(written.toByteArray()) as Either.Right).value
    }

    @Test
    fun bitcoinKmpReadsTheElementUnsigned() {
        val element = psbt.outputs[1].derivationPaths.getValue(key).keyPath.path.last()
        println("L-1 fact: KeyPath.path holds $element for the element ff ff ff ff; isHardened = ${DeterministicWallet.isHardened(element)}")
        assertEquals(4_294_967_295L, element)
        assertTrue(DeterministicWallet.isHardened(element))
    }

    @Test
    fun noKeyPathHoldsANegativeElement() {
        // So no reading of a PSBT gives one either
        val negative = assertThrows(IllegalArgumentException::class.java) { KeyPath(listOf(1L, -1L)) }
        val tooLarge = assertThrows(IllegalArgumentException::class.java) { KeyPath(listOf(1L, 0x1_0000_0000L)) }
        println("L-1 fact: KeyPath(listOf(1, -1)) throws \"${negative.message}\"; KeyPath(listOf(1, 2^32)) throws \"${tooLarge.message}\"")
    }

    @Test
    fun theAccountXpubDerivesNoKeyThere() {
        val refused = assertThrows(IllegalArgumentException::class.java) {
            Kat06.accountKey.derivePublicKey(listOf(1L, largest))
        }
        println("L-1 fact: accountKey.derivePublicKey(listOf(1, 4294967295)) throws \"${refused.message}\"")
    }

    @Test
    fun verifyOutputSaysMismatch() {
        val proof = psbt.verifyOutput(1, Kat06.account)
        println("L-1 fact: verifyOutput = $proof for the P2WPKH of m/84'/1'/0'/1/${largest - DeterministicWallet.hardenedKeyIndex}' (the element's key)")
        assertEquals(OutputOwnership.Mismatch, proof)
    }

    @Test
    fun thePsbtIsRefusedAsAFalseClaimAndTheReviewFlagsIt() {
        val atReview = Kat06.gate(psbt)
        val signed = Kat06.sign(psbt)
        println("L-1 fact: gate = ${atReview?.message}; signer = ${(signed as? Either.Left)?.value?.message}")
        assertEquals(falseClaim, atReview?.message)
        assertEquals(atReview, (signed as Either.Left).value)
        assertEquals(PsbtOutputOwnership.ClaimMismatch, Kat06.ownership(psbt)[1])
    }
}
