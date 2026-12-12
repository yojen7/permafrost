// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e, MIT License; see NOTICE).
// Changed for Permafrost in 2026: trimmed to what Permafrost reaches; the parts are solved as
// equations, every part is checked against the others, and what is kept is bounded.

package com.gorunjinian.bcur.fountain

import com.gorunjinian.bcur.CRC32
import com.gorunjinian.bcur.ResultType
import java.util.BitSet

/**
 * Fountain Decoder for Multipart UR (MUR).
 *
 * Reassembles a message from fountain-coded parts, supporting both
 * pure fragments and mixed (XOR) fragments for error recovery.
 *
 * Each part says that the XOR of some fragments is its data: an equation over GF(2). The decoder
 * keeps the equations it has in reduced row echelon form, at most one per fragment, so what it holds
 * never outgrows the message whatever is sent. A part that adds nothing new must agree with what is
 * known, and a part that contradicts the others fails the whole message: frames that disagree are
 * never joined into bytes that no frame says. The message is complete as soon as the parts determine
 * every fragment, whatever their order.
 *
 * A message may declare up to [MAX_PART_COUNT] fragments. The first part's count sizes the decoder
 * and every part costs work in proportion to it, so a part declaring two billion fragments is
 * refused rather than allowed to exhaust the memory.
 */
class FountainDecoder {
    private var seqLen: Int = 0
    private var expectedFragmentLen: Int = 0
    private var expectedMessageLen: Int = 0
    private var expectedChecksum: Long = 0

    /**
     * The equations so far: rows[p], when set, holds the fragments p and others whose XOR is its
     * data, p is the lowest of them, and no other row holds p.
     */
    private var rows: Array<Row?> = emptyArray()

    /** The parts that told the decoder something new: the rank of the equations. */
    var processedPartsCount: Int = 0
        private set

    var result: Result? = null
        private set

    val expectedPartCount: Int
        get() = seqLen

    val estimatedPercentComplete: Double
        get() {
            if (processedPartsCount == 0) return 0.0
            return minOf(0.99, processedPartsCount.toDouble() / expectedPartCount)
        }

    fun receivePart(encoderPart: FountainEncoder.Part): Boolean {
        if (result != null) return false
        if (!validatePart(encoderPart)) return false

        val indexes = BitSet(expectedPartCount)
        for (i in FountainUtils.chooseFragments(encoderPart.seqNum, encoderPart.seqLen, encoderPart.checksum)) {
            indexes.set(i)
        }
        add(indexes, encoderPart.data.copyOf())
        return true
    }

    private fun add(indexes: BitSet, data: ByteArray) {
        // Take out every fragment already a row's lowest. A row holds no other row's lowest, so one
        // pass upward leaves none.
        var i = indexes.nextSetBit(0)
        while (i >= 0) {
            val row = rows[i]
            if (row != null) {
                indexes.xor(row.indexes)
                xorInto(data, row.data)
            }
            i = indexes.nextSetBit(i + 1)
        }

        val lowest = indexes.nextSetBit(0)
        if (lowest < 0) {
            // Nothing new: the part must say what the others already do
            if (data.any { it != 0.toByte() }) fail("A part contradicts the others")
            return
        }
        for (row in rows) {
            if (row != null && row.indexes.get(lowest)) {
                row.indexes.xor(indexes)
                xorInto(row.data, data)
            }
        }
        rows[lowest] = Row(indexes, data)
        processedPartsCount++
        if (processedPartsCount == expectedPartCount) finish()
    }

    /** Every fragment is known: each row is now that fragment alone. */
    private fun finish() {
        val message = joinFragments(rows.map { it!!.data }, expectedMessageLen)
        val last = rows.last()!!.data
        val padding = expectedMessageLen - (expectedPartCount - 1) * expectedFragmentLen
        result = when {
            (padding until last.size).any { last[it] != 0.toByte() } -> Result(ResultType.FAILURE, null, "Padding is not zero")
            CRC32.compute(message) != expectedChecksum -> Result(ResultType.FAILURE, null, "Invalid checksum")
            else -> Result(ResultType.SUCCESS, message, null)
        }
        rows = emptyArray()
    }

    private fun fail(error: String) {
        result = Result(ResultType.FAILURE, null, error)
        rows = emptyArray()
    }

    private fun validatePart(part: FountainEncoder.Part): Boolean {
        // Sequence numbers start at 1; 0 or a negative one names no fragment
        if (part.seqNum < 1) return false
        if (seqLen == 0) {
            // The first part sizes the decoder, so check it before anything is allocated: a
            // fragment count within the limit, and a message that fills that many fragments of
            // this part's length, the last one at least in part
            if (part.seqLen !in 1..MAX_PART_COUNT) return false
            if (part.data.isEmpty() || part.messageLen < 1) return false
            if (part.messageLen.toLong() > part.seqLen.toLong() * part.data.size) return false
            if (part.messageLen.toLong() <= (part.seqLen - 1).toLong() * part.data.size) return false
            seqLen = part.seqLen
            expectedMessageLen = part.messageLen
            expectedChecksum = part.checksum
            expectedFragmentLen = part.data.size
            rows = arrayOfNulls(part.seqLen)
            return true
        }

        return expectedPartCount == part.seqLen &&
                expectedMessageLen == part.messageLen &&
                expectedChecksum == part.checksum &&
                expectedFragmentLen == part.data.size
    }

    private class Row(val indexes: BitSet, val data: ByteArray)

    class Result(
        val type: ResultType,
        val data: ByteArray?,
        val error: String?
    )

    companion object {
        /**
         * The most fragments a message may declare. Scanning that many animated QR frames takes the
         * better part of an hour, and at 100 bytes a fragment (a common size) it is a 1 MB message.
         */
        const val MAX_PART_COUNT = 10_000

        private fun xorInto(target: ByteArray, other: ByteArray) {
            for (i in target.indices) target[i] = (target[i].toInt() xor other[i].toInt()).toByte()
        }

        fun joinFragments(fragments: List<ByteArray>, messageLen: Int): ByteArray {
            val totalSize = fragments.sumOf { it.size }
            val concatenated = ByteArray(totalSize)
            var offset = 0
            for (fragment in fragments) {
                fragment.copyInto(concatenated, offset)
                offset += fragment.size
            }
            return concatenated.copyOfRange(0, messageLen)
        }
    }
}
