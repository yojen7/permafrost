// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e), MIT License; see
// NOTICE; bcur-kotlin ports it from Sparrow's hummingbird (Apache License 2.0). Changed for
// Permafrost in 2026: trimmed, made strict and rewritten; the parts are solved as equations.

package io.github.yojen7.permafrost.core.qr.ur

import java.util.BitSet
import java.util.zip.CRC32

/**
 * Joins the parts of one fountain-coded message, the first part taken deciding which.
 *
 * Each part says that the XOR of some fragments is its data: an equation over GF(2). The decoder
 * keeps the equations in reduced row echelon form, one row per fragment at most, so what it holds
 * never outgrows the message and a part costs the same however many came before. A part that adds
 * nothing new must agree with what is known; one that contradicts the parts taken fails the message,
 * so frames that disagree are never joined into bytes no frame says. The message is complete as soon
 * as the parts determine every fragment, in any order; then its padding must be zero and its CRC-32
 * the one the parts declare.
 */
internal class FountainDecoder {

    sealed interface Result {
        class Complete(val message: ByteArray) : Result
        data class Failed(val failure: UrDecoder.Failure) : Result
    }

    private var seqLen = 0
    private var messageLen = 0
    private var checksum = 0L
    private var fragmentLen = 0
    private lateinit var chooser: FragmentChooser

    /** rows[p], when set: fragments p and others, p the lowest, whose XOR is data. No other row holds p. */
    private var rows: Array<Row?> = emptyArray()

    /** How many parts told the decoder something new: the rank of the equations. */
    var known = 0
        private set

    var result: Result? = null
        private set

    /** The message's fragment count, 0 before the first part. */
    val partCount: Int get() = seqLen

    /**
     * Takes [part] if it belongs to this message, which the first part taken decides: false if it
     * doesn't, or describes a message no encoder makes. A taken part may finish the message.
     */
    fun receive(part: FountainPart): Boolean {
        if (result != null || part.seqNum < 1) return false
        if (seqLen == 0) {
            if (!start(part)) return false
        } else if (part.seqLen != seqLen || part.messageLen != messageLen || part.checksum != checksum || part.data.size != fragmentLen) {
            return false
        }
        val indexes = BitSet(seqLen)
        for (i in chooser.choose(part.seqNum, checksum)) indexes.set(i)
        add(indexes, part.data.copyOf())
        return true
    }

    /** The first part sizes the decoder, so it is checked before anything is allocated. */
    private fun start(part: FountainPart): Boolean {
        // A fragment count, fragment length, and total message size within limits, and a message
        // that fills that many fragments of this part's length, the last one at least in part
        if (part.seqLen !in 1..UrDecoder.MAX_PART_COUNT ||
            part.data.isEmpty() ||
            exceedsSizeCaps(part) ||
            part.messageLen !in 1..UrDecoder.MAX_MESSAGE_LEN
        ) return false
        val totalBytes = part.seqLen.toLong() * part.data.size
        if (part.messageLen.toLong() > totalBytes) return false
        if (part.messageLen.toLong() <= (part.seqLen - 1).toLong() * part.data.size) return false
        if (totalBytes > UrDecoder.MAX_MESSAGE_LEN.toLong() + UrDecoder.MAX_FRAGMENT_LEN) return false
        seqLen = part.seqLen
        messageLen = part.messageLen
        checksum = part.checksum
        fragmentLen = part.data.size
        chooser = FragmentChooser(seqLen)
        rows = arrayOfNulls(seqLen)
        return true
    }

    private fun add(indexes: BitSet, data: ByteArray) {
        // Take out every fragment that is a row's lowest. A row holds no other row's lowest, so one
        // pass upward leaves none.
        var i = indexes.nextSetBit(0)
        while (i >= 0) {
            rows[i]?.let { row ->
                indexes.xor(row.indexes)
                xorInto(data, row.data)
            }
            i = indexes.nextSetBit(i + 1)
        }
        val lowest = indexes.nextSetBit(0)
        if (lowest < 0) {
            // Nothing new: the part must say what the others already do
            if (data.any { it != 0.toByte() }) finish(Result.Failed(UrDecoder.Failure.CONTRADICTION))
            return
        }
        for (row in rows) {
            if (row != null && row.indexes[lowest]) {
                row.indexes.xor(indexes)
                xorInto(row.data, data)
            }
        }
        rows[lowest] = Row(indexes, data)
        if (++known == seqLen) finish(join())
    }

    /** Every fragment is known, so each row is that fragment alone. */
    private fun join(): Result {
        val totalBytes = seqLen.toLong() * fragmentLen
        if (totalBytes > Int.MAX_VALUE || totalBytes < messageLen.toLong()) {
            return Result.Failed(UrDecoder.Failure.CHECKSUM)
        }
        val message = ByteArray(totalBytes.toInt())
        for (p in 0 until seqLen) {
            val row = rows[p] ?: return Result.Failed(UrDecoder.Failure.CHECKSUM)
            row.data.copyInto(message, p * fragmentLen)
        }
        // The padding is checked where it lies, with no copy of it
        var paddingIsZero = true
        for (i in messageLen until message.size) if (message[i] != 0.toByte()) paddingIsZero = false
        val crc = CRC32().apply { update(message, 0, messageLen) }.value
        return if (!paddingIsZero || crc != checksum) {
            Result.Failed(UrDecoder.Failure.CHECKSUM)
        } else {
            Result.Complete(if (messageLen == message.size) message else message.copyOf(messageLen))
        }
    }

    private fun finish(outcome: Result) {
        result = outcome
        rows = emptyArray()
    }

    private class Row(val indexes: BitSet, val data: ByteArray)

    companion object {
        /** Whether [part], as a first part, declares a fragment or a message over the size caps. */
        fun exceedsSizeCaps(part: FountainPart): Boolean =
            part.seqNum >= 1 && (part.data.size > UrDecoder.MAX_FRAGMENT_LEN || part.messageLen > UrDecoder.MAX_MESSAGE_LEN)

        private fun xorInto(target: ByteArray, other: ByteArray) {
            for (i in target.indices) target[i] = (target[i].toInt() xor other[i].toInt()).toByte()
        }
    }
}
