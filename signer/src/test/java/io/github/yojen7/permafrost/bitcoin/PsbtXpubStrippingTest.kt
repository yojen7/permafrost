package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.internal.PsbtUtils
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.btc.psbt.ParseFailure
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The strip-and-retry that reads PSBTs whose global xpubs bitcoin-kmp rejects. It parses
 * attacker-supplied bytes on every scan and before every signing, so whatever it is given it must
 * return, and it must remove the xpub entries and nothing else.
 */
class PsbtXpubStrippingTest {

    private val magic = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xFF.toByte())

    /**
     * 15 bytes: the magic, a key length written as the 9-byte compact size `ff f7ffffffffffffff`,
     * and key type 0x01. `readVarint` returns that length as a negative Long (-9). It passed the
     * `pos + keyLen > size` check and `pos += keyLen` moved the cursor back to where it started, so
     * the loop never ended. A QR code with these bytes pinned a core and froze the scanner.
     */
    @Test(timeout = 10_000)
    fun negativeKeyLengthIsRejectedInsteadOfLoopingForever() {
        val bytes = magic + ByteVector("fff7ffffffffffffff01").toByteArray()
        // bitcoin-kmp throws on these bytes, where vaultovich returned a failure: the app's reader
        // turns either into "not a PSBT" and runs the strip-and-retry
        assertTrue("bitcoin-kmp rejects these bytes, so the strip-and-retry runs", runCatching { Psbt.read(bytes) }.getOrNull() !is Either.Right)
        assertNull(PsbtUtils.readPsbt(bytes))

        assertNull(PsbtUtils.stripGlobalXpubs(bytes))
    }

    @Test(timeout = 10_000)
    fun negativeValueLengthIsRejectedInsteadOfLoopingForever() {
        // A one-byte key of type 0x01, then a value length that reads as -11: exactly the bytes
        // back to the key length, so the same entry was read again and again
        val bytes = magic + ByteVector("0101fff5ffffffffffffff").toByteArray()

        assertNull(PsbtUtils.stripGlobalXpubs(bytes))
    }

    @Test
    fun malformedGlobalXpubIsStillStrippedAndNothingElseChanges() {
        val key = DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey
        val prevTx = Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
            listOf(TxOut(Satoshi(50_000), Script.pay2wpkh(key))),
            0
        )
        val tx = Transaction(
            2,
            listOf(TxIn(OutPoint(prevTx, 0L), ByteVector.empty, 0xfffffffdL)),
            listOf(TxOut(Satoshi(49_000), Script.pay2wpkh(key))),
            0
        )
        val input = Input.WitnessInput.PartiallySignedWitnessInput(
            prevTx.txOut[0], prevTx, null, emptyMap(), emptyMap(), null, null,
            emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        val output = Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList())
        val original = Psbt.write(Psbt(Global(0, tx, emptyList(), emptyList()), listOf(input), listOf(output))).toByteArray()

        // A PSBT_GLOBAL_XPUB entry whose key is 11 bytes long (it must be 79) at the start of the global map
        val badXpub = byteArrayOf(11, 0x01) + ByteArray(10) { 0x42 } + byteArrayOf(4) + ByteVector("deadbeef").toByteArray()
        val withBadXpub = original.copyOfRange(0, 5) + badXpub + original.copyOfRange(5, original.size)
        assertTrue("bitcoin-kmp must reject it, or this tests nothing", Psbt.read(withBadXpub) is Either.Left)

        assertArrayEquals(original, PsbtUtils.stripGlobalXpubs(withBadXpub))
        assertArrayEquals(original, Psbt.write(PsbtUtils.readPsbt(withBadXpub)!!).toByteArray())

        val duplicateXpub = original.copyOfRange(0, 5) + badXpub + badXpub + original.copyOfRange(5, original.size)
        assertEquals(Either.Left(ParseFailure.DuplicateKeys), Psbt.read(duplicateXpub))
        assertNull("a duplicate-key failure must not trigger stripping", PsbtUtils.readPsbt(duplicateXpub))
    }

    @Test
    fun fallbackRejectsNonMinimalKeyAndValueLengthsAtEveryWidth() {
        val widths = listOf(
            byteArrayOf(0xfd.toByte(), 1, 0),
            byteArrayOf(0xfe.toByte(), 1, 0, 0, 0),
            byteArrayOf(0xff.toByte(), 1, 0, 0, 0, 0, 0, 0, 0),
        )
        for (length in widths) {
            val nonMinimalKey = magic + length + byteArrayOf(0x01, 0, 0)
            val nonMinimalValue = magic + byteArrayOf(0x01, 0x01) + length + byteArrayOf(0)
            assertNull(PsbtUtils.stripGlobalXpubs(nonMinimalKey))
            assertNull(PsbtUtils.stripGlobalXpubs(nonMinimalValue))
        }
    }
}
