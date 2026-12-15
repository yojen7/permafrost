package io.github.yojen7.permafrost.core.qr

import io.github.yojen7.permafrost.core.qr.ur.Bytewords
import java.util.zip.CRC32

/**
 * BC-UR frames written byte by byte, for the frames no honest encoder makes: CBOR of the wrong
 * shape, fields out of range, parts that contradict each other. Only the Bytewords step is
 * Permafrost's own.
 */
internal object UrTestFrames {

    /** A single-part UR of [type] whose CBOR is [cbor], whatever it holds. */
    fun single(type: String, cbor: ByteArray): String = "ur:$type/" + Bytewords.encode(cbor)

    /** A multi-part UR frame whose text says part [seqNum] of [seqLen] and whose CBOR is [cbor]. */
    fun part(type: String, seqNum: Long, seqLen: Long, cbor: ByteArray): String =
        "ur:$type/$seqNum-$seqLen/" + Bytewords.encode(cbor)

    /** The shortest head of a CBOR item of [majorType] with argument [value]. */
    fun head(majorType: Int, value: Long): ByteArray {
        val m = majorType shl 5
        return when {
            value < 24 -> byteArrayOf((m or value.toInt()).toByte())
            value <= 0xFF -> byteArrayOf((m or 24).toByte(), value.toByte())
            value <= 0xFFFF -> byteArrayOf((m or 25).toByte(), (value shr 8).toByte(), value.toByte())
            value <= 0xFFFF_FFFFL -> byteArrayOf((m or 26).toByte()) + ByteArray(4) { (value shr (24 - 8 * it)).toByte() }
            else -> byteArrayOf((m or 27).toByte()) + ByteArray(8) { (value shr (56 - 8 * it)).toByte() }
        }
    }

    fun uint(value: Long) = head(0, value)

    fun byteString(data: ByteArray) = head(2, data.size.toLong()) + data

    /** A fountain part's CBOR, `[seqNum, seqLen, messageLen, checksum, data]`. */
    fun partCbor(seqNum: Long, seqLen: Long, messageLen: Long, checksum: Long, data: ByteArray): ByteArray =
        head(4, 5) + uint(seqNum) + uint(seqLen) + uint(messageLen) + uint(checksum) + byteString(data)

    fun crc32(data: ByteArray): Long = CRC32().apply { update(data) }.value

    /** [message] in [count] fragments of one length, the last padded with zeros, as UR splits it. */
    fun fragments(message: ByteArray, count: Int): List<ByteArray> {
        val length = (message.size + count - 1) / count
        return List(count) { i -> ByteArray(length).also { message.copyInto(it, 0, i * length, minOf(message.size, i * length + length)) } }
    }

    fun xor(a: ByteArray, b: ByteArray) = ByteArray(a.size) { (a[it].toInt() xor b[it].toInt()).toByte() }

    /**
     * A change to bytes [offset] to [offset] + 7 of a [length]-byte message that leaves its CRC-32 as
     * it was, whatever the message. CRC-32 is affine (crc(m ^ d) = crc(m) ^ crc(d) ^ crc(0)), so with
     * byte [offset] flipped, four chosen bytes after it cancel the change: 32 linear equations in 32
     * bits, solved here. CRC-32 detects errors; it doesn't authenticate.
     */
    fun crcPreservingDelta(length: Int, offset: Int): ByteArray {
        val zero = crc32(ByteArray(length))
        fun effect(d: ByteArray) = crc32(d) xor zero
        val delta = ByteArray(length).also { it[offset] = 1 }
        // The effect of each bit of bytes offset + 4 to offset + 7, kept reduced, with the bits it is made of
        val basis = arrayOfNulls<Pair<Long, Long>>(32)
        for (j in 0 until 32) {
            var v = effect(ByteArray(length).also { it[offset + 4 + j / 8] = (1 shl (j % 8)).toByte() })
            var m = 1L shl j
            for (bit in 31 downTo 0) {
                if (v shr bit and 1L == 0L) continue
                val b = basis[bit]
                if (b == null) { basis[bit] = v to m; break }
                v = v xor b.first; m = m xor b.second
            }
        }
        var t = effect(delta)
        var mask = 0L
        for (bit in 31 downTo 0) {
            if (t shr bit and 1L == 0L) continue
            val b = basis[bit] ?: error("no solution")
            t = t xor b.first; mask = mask xor b.second
        }
        for (j in 0 until 32) if (mask shr j and 1L == 1L) delta[offset + 4 + j / 8] = (delta[offset + 4 + j / 8].toInt() xor (1 shl (j % 8))).toByte()
        check(crc32(delta) == zero)
        return delta
    }
}
