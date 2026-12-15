package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.domain.service.psbt.SilentPaymentFieldGate
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.psbt.DataEntry
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.ParseFailure
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Permafrost has no silent payments, so a PSBT carrying any BIP-375 or BIP-376 field is refused
 * whole, before anything signs it ([SilentPaymentFieldGate], run by the signing gate, `SigningGate`,
 * for the review and for signing). Both read the PSBT through `android.util.Base64`, which JVM
 * tests lack, so the gate itself is checked here.
 */
class SilentPaymentFieldGateTest {

    private val key = PrivateKey(ByteArray(32) { 7 }).publicKey()

    /** A PSBT v2 with one P2WPKH input and one output, carrying [global], [input] and [output] entries. */
    private fun psbt(
        global: List<DataEntry> = emptyList(),
        input: List<DataEntry> = emptyList(),
        output: List<DataEntry> = emptyList(),
    ): Psbt {
        val tx = Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0L), ByteVector.empty, 0xfffffffdL)),
            listOf(TxOut(Satoshi(49_000), Script.pay2wpkh(key))),
            0
        )
        val psbtInput = Input.WitnessInput.PartiallySignedWitnessInput(
            TxOut(Satoshi(50_000), Script.pay2wpkh(key)), null, null, emptyMap(), emptyMap(),
            null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, input
        )
        return Psbt(
            Global(2, tx, emptyList(), global),
            listOf(psbtInput),
            listOf(Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), output))
        )
    }

    /** An entry of [type], keyed by a 33-byte key as the per-scan-key fields are. */
    private fun entry(type: Int, keyData: Int = 33) =
        DataEntry(ByteVector(byteArrayOf(type.toByte()) + ByteArray(keyData) { 2 }), ByteVector(ByteArray(33) { 3 }))

    @Test
    fun theFieldTypesAreTheOnesBip375AndBip376Register() {
        // The gate keeps its own copy: vaultovich's, from its silent-payment code, was checked
        // against it while vaultovich was the library (PSBT_GLOBAL_SP_ECDH_SHARE 0x07,
        // PSBT_GLOBAL_SP_DLEQ 0x08; PSBT_IN_SP_ECDH_SHARE 0x1d, PSBT_IN_SP_DLEQ 0x1e,
        // PSBT_IN_SP_SPEND_BIP32_DERIVATION 0x1f, PSBT_IN_SP_TWEAK 0x20; PSBT_OUT_SP_V0_INFO 0x09,
        // PSBT_OUT_SP_V0_LABEL 0x0a)
        assertEquals(setOf(0x07L, 0x08L), SilentPaymentFieldGate.GLOBAL_TYPES)
        assertEquals(setOf(0x1dL, 0x1eL, 0x1fL, 0x20L), SilentPaymentFieldGate.INPUT_TYPES)
        assertEquals(setOf(0x09L, 0x0aL), SilentPaymentFieldGate.OUTPUT_TYPES)
    }

    @Test
    fun aPsbtWithoutSilentPaymentFieldsPasses() {
        assertNull(SilentPaymentFieldGate.refusal(psbt()))
        // Other unknown entries, such as a proprietary one (0xfc), are not silent-payment data
        assertNull(SilentPaymentFieldGate.refusal(psbt(global = listOf(entry(0xfc)), input = listOf(entry(0xfc)), output = listOf(entry(0xfc)))))
    }

    @Test
    fun everySilentPaymentFieldIsRefusedInItsMap() {
        for (type in SilentPaymentFieldGate.GLOBAL_TYPES) {
            assertEquals("global $type", SilentPaymentFieldGate.REFUSAL, SilentPaymentFieldGate.refusal(psbt(global = listOf(entry(type.toInt())))))
        }
        for (type in SilentPaymentFieldGate.INPUT_TYPES) {
            assertEquals("input $type", SilentPaymentFieldGate.REFUSAL, SilentPaymentFieldGate.refusal(psbt(input = listOf(entry(type.toInt())))))
            // PSBT_IN_SP_TWEAK has no key data
            assertEquals("input $type", SilentPaymentFieldGate.REFUSAL, SilentPaymentFieldGate.refusal(psbt(input = listOf(entry(type.toInt(), keyData = 0)))))
        }
        for (type in SilentPaymentFieldGate.OUTPUT_TYPES) {
            assertEquals("output $type", SilentPaymentFieldGate.REFUSAL, SilentPaymentFieldGate.refusal(psbt(output = listOf(entry(type.toInt(), keyData = 0)))))
        }
    }

    @Test
    fun aTypeWrittenInMoreBytesThanItNeedsIsStillRecognized() {
        val tweakAsThreeBytes = DataEntry(ByteVector(byteArrayOf(0xfd.toByte(), 0x20, 0x00)), ByteVector(ByteArray(32) { 1 }))
        assertEquals(SilentPaymentFieldGate.REFUSAL, SilentPaymentFieldGate.refusal(psbt(input = listOf(tweakAsThreeBytes))))

        assertEquals(0x20L, SilentPaymentFieldGate.keyType(ByteVector(byteArrayOf(0xfe.toByte(), 0x20, 0, 0, 0))))
        assertEquals(0x09L, SilentPaymentFieldGate.keyType(ByteVector(byteArrayOf(0x09, 0x01))))
        assertNull(SilentPaymentFieldGate.keyType(ByteVector.empty))
        assertNull(SilentPaymentFieldGate.keyType(ByteVector(byteArrayOf(0xfd.toByte(), 0x20))))
    }

    @Test
    fun aTweakReadFromTheWireIsRefused() {
        // As a coordinator would send it: PSBT_IN_SP_TWEAK in a PSBT, written and read back.
        // bitcoin-kmp reads PSBT version 0 only, so a version 2 one is unreadable and refused as
        // such before the gate; in version 0 the gate refuses it
        val tweak = DataEntry(ByteVector(byteArrayOf(0x20)), ByteVector(ByteArray(32) { 5 }))
        val v2 = psbt(input = listOf(tweak))
        assertEquals(Either.Left(ParseFailure.UnsupportedPsbtVersion(2)), Psbt.read(Psbt.write(v2).toByteArray()))
        val v0 = v2.copy(global = v2.global.copy(version = 0))
        val read = (Psbt.read(Psbt.write(v0).toByteArray()) as Either.Right).value
        assertEquals(SilentPaymentFieldGate.REFUSAL, SilentPaymentFieldGate.refusal(read))
    }
}
