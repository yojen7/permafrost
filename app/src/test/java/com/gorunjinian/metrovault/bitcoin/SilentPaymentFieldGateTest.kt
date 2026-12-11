package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.domain.service.psbt.SilentPaymentFieldGate
import com.gorunjinian.vaultovich.ByteVector
import com.gorunjinian.vaultovich.ByteVector32
import com.gorunjinian.vaultovich.DataEntry
import com.gorunjinian.vaultovich.Global
import com.gorunjinian.vaultovich.Input
import com.gorunjinian.vaultovich.OutPoint
import com.gorunjinian.vaultovich.Output
import com.gorunjinian.vaultovich.PrivateKey
import com.gorunjinian.vaultovich.Psbt
import com.gorunjinian.vaultovich.Satoshi
import com.gorunjinian.vaultovich.Script
import com.gorunjinian.vaultovich.Transaction
import com.gorunjinian.vaultovich.TxId
import com.gorunjinian.vaultovich.TxIn
import com.gorunjinian.vaultovich.TxOut
import com.gorunjinian.vaultovich.silentpayments.Bip374Fields
import com.gorunjinian.vaultovich.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Permafrost has no silent payments, so a PSBT carrying any BIP-375 or BIP-376 field is refused
 * whole, before anything signs it ([SilentPaymentFieldGate], run by `Wallet.signingBlockedReason`
 * for the review and by `Wallet.signPsbt`). Those two read the PSBT through `android.util.Base64`,
 * which JVM tests lack, so the gate itself is checked here.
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
            Global(2, tx, emptyList(), global, fallbackLocktime = 0L),
            listOf(psbtInput),
            listOf(Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), output))
        )
    }

    /** An entry of [type], keyed by a 33-byte key as the per-scan-key fields are. */
    private fun entry(type: Int, keyData: Int = 33) =
        DataEntry(ByteVector(byteArrayOf(type.toByte()) + ByteArray(keyData) { 2 }), ByteVector(ByteArray(33) { 3 }))

    @Test
    fun theFieldTypesAreTheOnesBip375AndBip376Register() {
        // The gate keeps its own copy, so it stays when vaultovich's silent payments go
        assertEquals(
            setOf(Bip374Fields.PSBT_GLOBAL_SP_ECDH_SHARE, Bip374Fields.PSBT_GLOBAL_SP_DLEQ).map { it.toLong() }.toSet(),
            SilentPaymentFieldGate.GLOBAL_TYPES
        )
        assertEquals(
            setOf(
                Bip374Fields.PSBT_IN_SP_ECDH_SHARE, Bip374Fields.PSBT_IN_SP_DLEQ,
                Bip374Fields.PSBT_IN_SP_SPEND_BIP32_DERIVATION, Bip374Fields.PSBT_IN_SP_TWEAK
            ).map { it.toLong() }.toSet(),
            SilentPaymentFieldGate.INPUT_TYPES
        )
        assertEquals(
            setOf(Bip374Fields.PSBT_OUT_SP_V0_INFO, Bip374Fields.PSBT_OUT_SP_V0_LABEL).map { it.toLong() }.toSet(),
            SilentPaymentFieldGate.OUTPUT_TYPES
        )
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
        // As a coordinator would send it: PSBT_IN_SP_TWEAK in a PSBT v2, written and read back
        val tweak = DataEntry(ByteVector(byteArrayOf(0x20)), ByteVector(ByteArray(32) { 5 }))
        val read = (Psbt.read(Psbt.write(psbt(input = listOf(tweak))).toByteArray()) as Either.Right).value
        assertEquals(SilentPaymentFieldGate.REFUSAL, SilentPaymentFieldGate.refusal(read))
    }
}
