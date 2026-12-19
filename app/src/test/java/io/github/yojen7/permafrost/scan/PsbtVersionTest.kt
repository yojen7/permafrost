package io.github.yojen7.permafrost.scan

import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.Signed
import io.github.yojen7.permafrost.bitcoin.walletKey
import io.github.yojen7.permafrost.bitcoin.Kat06
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.PsbtUtils
import io.github.yojen7.permafrost.domain.service.scan.InvalidKind
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.psbt.ParseFailure
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * A PSBT of version 2 (BIP-370), which Bitcoin Core 32.1 writes by default (createpsbt,
 * walletcreatefundedpsbt and converttopsbt take psbt_version=2 unless told otherwise). bitcoin-kmp
 * reads version 0 only, so Permafrost reads no such PSBT and signs none; the scan says which
 * version it is and how to export one it reads, instead of calling it damaged.
 */
class PsbtVersionTest {

    private val v2 = PsbtV2.of(Kat06.psbt)

    @Test
    fun `kat-06 written as version 2 is well formed up to the version, which bitcoin-kmp refuses`() {
        // bitcoin-kmp reads the global map and stops at its version field: the copy is well formed
        val read = Psbt.read(v2)
        assertEquals(ParseFailure.UnsupportedPsbtVersion(2), (read as Either.Left).value)
        assertEquals(2L, PsbtUtils.unreadVersion(v2))
        assertNull(PsbtUtils.unreadVersion(Psbt.write(Kat06.psbt).toByteArray()))
    }

    @Test
    fun `the scan names a version 2 PSBT and says how to export one Permafrost reads`() {
        val expected = "This is a version 2 PSBT. Permafrost reads version 0 only: export it as version 0 " +
            "(in Bitcoin Core, psbt_version=0)."
        for (text in listOf(Base64.getEncoder().encodeToString(v2), v2.joinToString("") { "%02x".format(it) })) {
            assertEquals(ScannedPayload.Invalid(InvalidKind.PSBT, expected), ScanPayloadClassifier.classifyText(text))
        }
    }

    @Test
    fun `a version 2 PSBT is never read, so never signed`() {
        assertNull(PsbtUtils.readPsbt(v2))
        val key = walletKey(Kat06.master, true)
        assertEquals(Signed.Refused(SigningRefusal(PsbtSigner.UNREADABLE)), Signer.sign(v2, key))
        assertEquals(Review.Unreadable(SigningRefusal(Signer.CANNOT_REVIEW)), Signer.review(v2, key))
    }

    @Test
    fun `version 0 still reads, with or without its version field, and damage is still called damage`() {
        val v0 = Psbt.write(Kat06.psbt).toByteArray()
        assertTrue(ScanPayloadClassifier.classifyText(Base64.getEncoder().encodeToString(v0)) is ScannedPayload.Psbt)
        // Version 0 written out in the field, as some coordinators do
        val explicit = PsbtV2.withGlobal(v0, byteArrayOf(0xfb.toByte()) to byteArrayOf(0, 0, 0, 0))
        assertTrue(ScanPayloadClassifier.classifyText(Base64.getEncoder().encodeToString(explicit)) is ScannedPayload.Psbt)

        val damaged = "This PSBT couldn't be read: it's damaged, or in a form Permafrost doesn't read. Export it from Sparrow again and scan it once more."
        // A version field of the wrong size is a damaged PSBT, not one of another version
        val badField = PsbtV2.withGlobal(v0, byteArrayOf(0xfb.toByte()) to byteArrayOf(2, 0, 0))
        val truncated = v0.copyOf(v0.size - 20)
        for (bytes in listOf(badField, truncated)) {
            assertNull(PsbtUtils.unreadVersion(bytes))
            assertEquals(
                ScannedPayload.Invalid(InvalidKind.PSBT, damaged),
                ScanPayloadClassifier.classifyText(Base64.getEncoder().encodeToString(bytes))
            )
        }
    }
}

/**
 * BIP-370's version 2 of a version 0 PSBT: the global unsigned transaction is replaced by its
 * version, lock time and input and output counts; each input gets its previous output and
 * sequence, each output its amount and script; and `PSBT_GLOBAL_VERSION` is 2. Every other
 * field is kept as it was.
 */
internal object PsbtV2 {
    private val MAGIC = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte())

    private class Entry(val key: ByteArray, val value: ByteArray)

    /** A field whose key is its type alone. */
    private fun field(type: Int, value: ByteArray) = Entry(byteArrayOf(type.toByte()), value)

    fun of(psbt: Psbt): ByteArray {
        val maps = maps(Psbt.write(psbt).toByteArray())
        val tx = psbt.global.tx
        require(maps.size == 1 + tx.txIn.size + tx.txOut.size)
        val global = maps[0].filterNot { it.key.contentEquals(byteArrayOf(0x00)) } + listOf(
            field(0x02, le(tx.version, 4)),
            field(0x03, le(tx.lockTime, 4)),
            field(0x04, compact(tx.txIn.size.toLong())),
            field(0x05, compact(tx.txOut.size.toLong())),
            field(0xfb, le(2, 4)),
        )
        val inputs = tx.txIn.mapIndexed { i, txIn ->
            val outPoint = OutPoint.write(txIn.outPoint)
            maps[1 + i] + listOf(
                field(0x0e, outPoint.copyOfRange(0, 32)),
                field(0x0f, outPoint.copyOfRange(32, 36)),
                field(0x10, le(txIn.sequence, 4)),
            )
        }
        val outputs = tx.txOut.mapIndexed { i, txOut ->
            maps[1 + tx.txIn.size + i] + listOf(
                field(0x03, le(txOut.amount.sat, 8)),
                field(0x04, txOut.publicKeyScript.toByteArray()),
            )
        }
        return write(listOf(global) + inputs + outputs)
    }

    /** [bytes], a PSBT, with [entry] (key, value) added to its global map. */
    fun withGlobal(bytes: ByteArray, entry: Pair<ByteArray, ByteArray>): ByteArray {
        val maps = maps(bytes).toMutableList()
        maps[0] = maps[0] + Entry(entry.first, entry.second)
        return write(maps)
    }

    /** The key-value maps of a PSBT, in order: the global one, then each input's and output's. */
    private fun maps(bytes: ByteArray): List<List<Entry>> {
        require(bytes.copyOfRange(0, 5).contentEquals(MAGIC))
        var i = 5
        fun compactAt(): Int {
            val first = bytes[i++].toInt() and 0xff
            val size = when (first) { 0xfd -> 2; 0xfe -> 4; 0xff -> 8; else -> return first }
            var n = 0L
            for (k in 0 until size) n = n or ((bytes[i++].toLong() and 0xff) shl (8 * k))
            return n.toInt()
        }
        val maps = ArrayList<List<Entry>>()
        var map = ArrayList<Entry>()
        while (i < bytes.size) {
            val keySize = compactAt()
            if (keySize == 0) {
                maps += map
                map = ArrayList()
                continue
            }
            val key = bytes.copyOfRange(i, i + keySize)
            i += keySize
            val valueSize = compactAt()
            map += Entry(key, bytes.copyOfRange(i, i + valueSize))
            i += valueSize
        }
        return maps
    }

    private fun write(maps: List<List<Entry>>): ByteArray = ByteArrayOutputStream().apply {
        write(MAGIC)
        for (map in maps) {
            for (entry in map) {
                write(compact(entry.key.size.toLong()))
                write(entry.key)
                write(compact(entry.value.size.toLong()))
                write(entry.value)
            }
            write(0)
        }
    }.toByteArray()

    private fun le(n: Long, size: Int) = ByteArray(size) { ((n shr (8 * it)) and 0xff).toByte() }

    private fun compact(n: Long): ByteArray = when {
        n < 0xfd -> byteArrayOf(n.toByte())
        n <= 0xffff -> byteArrayOf(0xfd.toByte()) + le(n, 2)
        n <= 0xffffffffL -> byteArrayOf(0xfe.toByte()) + le(n, 4)
        else -> byteArrayOf(0xff.toByte()) + le(n, 8)
    }
}
