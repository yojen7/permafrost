package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.XonlyPublicKey
import io.github.yojen7.permafrost.btc.psbt.DataEntry
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.TaprootBip32DerivationPath
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Permafrost signs native segwit (P2WPKH) coins only, and none has Taproot data, so a PSBT with an
 * input carrying any Taproot field (BIP-371, key types 0x13 to 0x18) is refused whole: at review
 * (the signing gate), from the wire as the review reads a scanned PSBT, and again at signing, with
 * the same reason.
 *
 * On copies of KAT kat-06 ([Kat06]) for the testnet wallet of the test mnemonic, whose one input
 * is a P2WPKH coin of the wallet; kat-06 itself signs. Public test data only.
 */
class TaprootInputFieldsTest {

    private val refused =
        "Input #0: This input carries Taproot data. Permafrost signs only native segwit (P2WPKH) coins, " +
            "which never have any, so this PSBT is malformed or has been tampered with. Don't use it: make the " +
            "transaction again in Sparrow."

    private val input = Kat06.psbt.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput

    /** The wallet's key that kat-06's input spends from, m/84'/1'/0'/0/0, as a Taproot key would be written. */
    private val xonly = XonlyPublicKey(Kat06.key(0, 0))

    private fun kat06With(change: (Input.WitnessInput.PartiallySignedWitnessInput) -> Input): Psbt =
        Kat06.psbt.copy(inputs = listOf(change(input)))

    /** kat-06 with [entry] among its input's entries, as bitcoin-kmp holds one it doesn't interpret. */
    private fun kat06WithEntry(entry: DataEntry): Psbt = kat06With { it.copy(unknown = it.unknown + entry) }

    private fun entry(key: ByteArray, valueSize: Int) = DataEntry(ByteVector(key), ByteVector(ByteArray(valueSize) { 3 }))

    /**
     * The refusal's message at review and at signing, which must be the same, for [psbt] as built
     * and as read back from its bytes; null when all sign.
     */
    private fun refusal(psbt: Psbt): String? {
        val readBack = Kat06.read(Kat06.write(psbt))
        val atReview = Kat06.gate(psbt)
        assertEquals("as read from the wire", atReview, Kat06.gate(readBack))
        assertEquals(
            "as the review reads it",
            atReview,
            SigningGate.refusal(readBack, walletKey(Kat06.master, true), scope = Kat06.scope)
        )
        for (candidate in listOf(psbt, readBack)) {
            val signed = Kat06.sign(candidate)
            if (atReview == null) {
                assertTrue("the review offers Sign, so the signer signs: $signed", signed is Either.Right)
            } else {
                assertTrue("the review refuses, so the signer signs nothing: $signed", signed is Either.Left)
                assertEquals(atReview, (signed as Either.Left).value)
            }
        }
        return atReview?.message
    }

    @Test
    fun aTaprootKeyDerivationOnAP2wpkhInputIsRefused() {
        // PSBT_IN_TAP_BIP32_DERIVATION (0x16), naming the very key the input spends from
        val derivation = TaprootBip32DerivationPath(emptyList(), Kat06.fingerprint, Kat06.accountPath.append(listOf(0L, 0L)))
        val psbt = kat06With { it.copy(taprootDerivationPaths = mapOf(xonly to derivation)) }

        assertEquals(refused, refusal(psbt))
    }

    @Test
    fun aTaprootKeySignatureOnAP2wpkhInputIsRefused() {
        // PSBT_IN_TAP_KEY_SIG (0x13): 64 bytes, and 65 with a sighash type
        for (size in listOf(64, 65)) {
            val psbt = kat06With { it.copy(taprootKeySignature = ByteVector(ByteArray(size) { 1 })) }
            assertEquals("$size bytes", refused, refusal(psbt))
        }
    }

    @Test
    fun theTaprootScriptPathFieldsAreRefused() {
        // bitcoin-kmp keeps these three among the entries it doesn't interpret
        for ((name, entry) in listOf(
            // <x-only key> <leaf hash> -> a signature
            "PSBT_IN_TAP_SCRIPT_SIG (0x14)" to entry(byteArrayOf(0x14) + ByteArray(64) { 2 }, 64),
            // <control block> -> the script and its leaf version
            "PSBT_IN_TAP_LEAF_SCRIPT (0x15)" to entry(byteArrayOf(0x15) + ByteArray(33) { 2 }, 35),
            "PSBT_IN_TAP_MERKLE_ROOT (0x18)" to entry(byteArrayOf(0x18), 32),
        )) {
            assertEquals(name, refused, refusal(kat06WithEntry(entry)))
        }
    }

    @Test
    fun aTaprootFieldWhoseTypeIsWrittenInMoreBytesThanItNeedsIsRefused() {
        // The key type is a compact size: 0xfd 0x13 0x00 is 0x13 too, and bitcoin-kmp, which reads
        // a key's first byte, doesn't take it for a Taproot key signature
        for (type in 0x13..0x18) {
            assertEquals("0x%02x as three bytes".format(type), refused, refusal(kat06WithEntry(entry(byteArrayOf(0xfd.toByte(), type.toByte(), 0x00), 32))))
            assertEquals("0x%02x as five bytes".format(type), refused, refusal(kat06WithEntry(entry(byteArrayOf(0xfe.toByte(), type.toByte(), 0, 0, 0), 32))))
        }
    }

    @Test
    fun nonMinimalAndProprietaryInputEntriesAreRefusedByTheirDecodedTypes() {
        val foreignKey = io.github.yojen7.permafrost.btc.DeterministicWallet.generate(ByteArray(32) { 9 }).publicKey.value.toByteArray()
        val cases = listOf(
            "2" to entry(byteArrayOf(0xfd.toByte(), 0x02, 0x00) + foreignKey, 71),
            "3" to entry(byteArrayOf(0xfd.toByte(), 0x03, 0x00), 4),
            "fc" to entry(byteArrayOf(0xfc.toByte()), 0),
        )
        for ((type, entry) in cases) {
            val expected = "Input #0: Permafrost won't sign this input: it carries PSBT input field " +
                "0x$type, which Permafrost doesn't support."
            assertEquals(type, expected, refusal(kat06WithEntry(entry)))
        }
    }

    @Test
    fun anEntryOfAnotherTypeIsRefusedByItsKeyType() {
        for (type in listOf(0x12, 0x19)) {
            val hex = "0x%02x".format(type)
            val expected = "Input #0: Permafrost won't sign this input: it carries PSBT input field " +
                "$hex, which Permafrost doesn't support."
            assertEquals(hex, expected, refusal(kat06WithEntry(entry(byteArrayOf(type.toByte(), 0x01), 4))))
        }
    }
}
