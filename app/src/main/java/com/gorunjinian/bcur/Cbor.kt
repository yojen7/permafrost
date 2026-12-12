// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e, MIT License; see NOTICE).
// Changed for Permafrost in 2026: trimmed to what Permafrost reaches; decoding made strict.

package com.gorunjinian.bcur

/**
 * Minimal CBOR encode/decode utilities for BC-UR.
 *
 * Only implements the subset needed for UR:
 * - Major type 0: Unsigned integers
 * - Major type 2: Byte strings
 * - Major type 4: Arrays
 *
 * This avoids pulling in a full CBOR library (which would break KMP/watchOS).
 *
 * Decoding is strict, so that no two readers can take the same bytes for different things: each
 * item must be of the major type asked for, with a definite length (additional information 0 to
 * 27), and must end within the data. Anything else is an [IllegalArgumentException].
 */
object Cbor {

    // --- Encoding ---

    fun encodeUnsignedInt(value: ULong): ByteArray {
        return when {
            value <= 23UL -> byteArrayOf(value.toByte())
            value <= 0xFFUL -> byteArrayOf(0x18, value.toByte())
            value <= 0xFFFFUL -> byteArrayOf(
                0x19,
                (value shr 8).toByte(),
                value.toByte()
            )
            value <= 0xFFFFFFFFUL -> byteArrayOf(
                0x1A.toByte(),
                (value shr 24).toByte(),
                (value shr 16).toByte(),
                (value shr 8).toByte(),
                value.toByte()
            )
            else -> byteArrayOf(
                0x1B.toByte(),
                (value shr 56).toByte(),
                (value shr 48).toByte(),
                (value shr 40).toByte(),
                (value shr 32).toByte(),
                (value shr 24).toByte(),
                (value shr 16).toByte(),
                (value shr 8).toByte(),
                value.toByte()
            )
        }
    }

    fun encodeByteString(data: ByteArray): ByteArray {
        val len = data.size.toULong()
        val header = when {
            len <= 23UL -> byteArrayOf((0x40 + len.toInt()).toByte())
            len <= 0xFFUL -> byteArrayOf(0x58, len.toByte())
            len <= 0xFFFFUL -> byteArrayOf(0x59, (len shr 8).toByte(), len.toByte())
            else -> byteArrayOf(
                0x5A.toByte(),
                (len shr 24).toByte(),
                (len shr 16).toByte(),
                (len shr 8).toByte(),
                len.toByte()
            )
        }
        return header + data
    }

    fun encodeArrayHeader(count: Int): ByteArray {
        val c = count.toULong()
        return when {
            c <= 23UL -> byteArrayOf((0x80 + c.toInt()).toByte())
            c <= 0xFFUL -> byteArrayOf(0x98.toByte(), c.toByte())
            c <= 0xFFFFUL -> byteArrayOf(0x99.toByte(), (c shr 8).toByte(), c.toByte())
            else -> byteArrayOf(
                0x9A.toByte(),
                (c shr 24).toByte(),
                (c shr 16).toByte(),
                (c shr 8).toByte(),
                c.toByte()
            )
        }
    }

    // --- Decoding ---

    private const val MAJOR_UNSIGNED = 0
    private const val MAJOR_BYTES = 2
    private const val MAJOR_ARRAY = 4

    /**
     * The head of the item at [offset], which must be of [majorType]: its argument (the value, the
     * length or the count) and the offset just after the head.
     */
    private fun decodeHead(data: ByteArray, offset: Int, majorType: Int): Pair<ULong, Int> {
        require(offset in data.indices) { "CBOR ends where an item should start" }
        val initial = data[offset].toInt() and 0xFF
        require(initial ushr 5 == majorType) { "Expected CBOR major type $majorType, got ${initial ushr 5}" }
        val size = when (val additionalInfo = initial and 0x1F) {
            in 0..23 -> return additionalInfo.toULong() to (offset + 1)
            24 -> 1
            25 -> 2
            26 -> 4
            27 -> 8
            else -> throw IllegalArgumentException("Unsupported CBOR additional information: $additionalInfo")
        }
        require(data.size - offset - 1 >= size) { "CBOR ends inside a head" }
        var value = 0UL
        for (i in 1..size) value = (value shl 8) or (data[offset + i].toULong() and 0xFFUL)
        return value to (offset + 1 + size)
    }

    fun decodeUnsignedInt(data: ByteArray, offset: Int): Pair<ULong, Int> =
        decodeHead(data, offset, MAJOR_UNSIGNED)

    fun decodeByteString(data: ByteArray, offset: Int): Pair<ByteArray, Int> {
        val (length, dataOffset) = decodeHead(data, offset, MAJOR_BYTES)
        require(length <= (data.size - dataOffset).toULong()) { "CBOR byte string runs past the end" }
        val end = dataOffset + length.toInt()
        return data.copyOfRange(dataOffset, end) to end
    }

    fun decodeArrayHeader(data: ByteArray, offset: Int): Pair<Int, Int> {
        val (count, itemsOffset) = decodeHead(data, offset, MAJOR_ARRAY)
        // Every item takes at least one byte
        require(count <= (data.size - itemsOffset).toULong()) { "CBOR array runs past the end" }
        return count.toInt() to itemsOffset
    }

    /**
     * Unwrap a CBOR byte string to get the raw bytes. [cbor] must be that one byte string and nothing
     * more.
     */
    fun unwrapByteString(cbor: ByteArray): ByteArray {
        val (data, end) = decodeByteString(cbor, 0)
        require(end == cbor.size) { "Bytes after the CBOR byte string" }
        return data
    }
}
