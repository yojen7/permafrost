// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e), MIT License; see
// NOTICE. Changed for Permafrost in 2026: trimmed, made strict and rewritten.

package io.github.yojen7.permafrost.core.qr.ur

/**
 * The CBOR (RFC 8949) a BC-UR needs. Read: unsigned integers, byte strings and arrays. Written:
 * those, and what the account export adds (text strings, maps with unsigned keys, tags and the two
 * booleans), which nothing here reads. Heads are written in their shortest form, and a map's keys
 * in ascending order, so one value has one encoding (RFC 8949 section 4.2.1).
 * [Reader] takes an item only as the major type asked for, with a definite
 * length that ends within the data, so no two readers take the same bytes for different things;
 * anything else is an [IllegalArgumentException]. A longer head than needed still reads as its value.
 */
internal object Cbor {
    const val UNSIGNED = 0
    const val BYTES = 2
    const val TEXT = 3
    const val ARRAY = 4
    const val MAP = 5
    const val TAG = 6

    /** The shortest head of an item of [majorType] whose argument is [value], 0 or more. */
    fun head(majorType: Int, value: Long): ByteArray {
        require(value >= 0) { "A CBOR head takes 0 or more" }
        val m = majorType shl 5
        val size = when {
            value < 24 -> return byteArrayOf((m or value.toInt()).toByte())
            value <= 0xFF -> 1
            value <= 0xFFFF -> 2
            value <= 0xFFFF_FFFFL -> 4
            else -> 8
        }
        val additionalInfo = 24 + size.countTrailingZeroBits()
        return byteArrayOf((m or additionalInfo).toByte()) + ByteArray(size) { (value shr (8 * (size - 1 - it))).toByte() }
    }

    fun byteString(bytes: ByteArray): ByteArray = head(BYTES, bytes.size.toLong()) + bytes

    fun unsigned(value: Long): ByteArray = head(UNSIGNED, value)

    fun text(text: String): ByteArray = text.toByteArray(Charsets.UTF_8).let { head(TEXT, it.size.toLong()) + it }

    fun bool(value: Boolean): ByteArray = byteArrayOf((if (value) 0xF5 else 0xF4).toByte())

    /** An array of [items], each a whole CBOR item already. */
    fun array(vararg items: ByteArray): ByteArray = items.fold(head(ARRAY, items.size.toLong())) { all, item -> all + item }

    /** A map from unsigned keys to whole CBOR items. The keys must be given in ascending order. */
    fun map(vararg entries: Pair<Long, ByteArray>): ByteArray {
        require(entries.asList().zipWithNext().all { (a, b) -> a.first < b.first }) { "CBOR map keys out of order" }
        return entries.fold(head(MAP, entries.size.toLong())) { all, (key, item) -> all + unsigned(key) + item }
    }

    /** [item], a whole CBOR item, under [tag]. */
    fun tagged(tag: Long, item: ByteArray): ByteArray = head(TAG, tag) + item

    /** The bytes of [cbor] if it is exactly one byte string, else null. */
    fun bytesOf(cbor: ByteArray): ByteArray? = try {
        Reader(cbor).run { byteString().also { end() } }
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Reads the items of [data] one after another. */
    class Reader(private val data: ByteArray) {
        private var offset = 0

        /** An unsigned integer no greater than [max]. */
        fun unsigned(max: Long): Long = head(UNSIGNED).also { require(it in 0..max) { "CBOR integer out of range" } }

        fun byteString(): ByteArray {
            val length = head(BYTES)
            require(length in 0..(data.size - offset)) { "CBOR byte string runs past the end" }
            return data.copyOfRange(offset, offset + length.toInt()).also { offset += length.toInt() }
        }

        /** An array's item count. Every item takes a byte at least, so the count is bounded by the data. */
        fun arrayHeader(): Int {
            val count = head(ARRAY)
            require(count in 0..(data.size - offset)) { "CBOR array runs past the end" }
            return count.toInt()
        }

        /** Nothing may follow the items read. */
        fun end() = require(offset == data.size) { "Bytes after the CBOR" }

        /** The argument of the head at [offset], which must be of [majorType]; negative if it doesn't fit a Long. */
        private fun head(majorType: Int): Long {
            require(offset < data.size) { "CBOR ends where an item should start" }
            val initial = data[offset++].toInt() and 0xFF
            require(initial ushr 5 == majorType) { "Expected CBOR major type $majorType, got ${initial ushr 5}" }
            val size = when (val additionalInfo = initial and 0x1F) {
                in 0..23 -> return additionalInfo.toLong()
                in 24..27 -> 1 shl (additionalInfo - 24)
                else -> throw IllegalArgumentException("Indefinite or reserved CBOR length: $additionalInfo")
            }
            require(data.size - offset >= size) { "CBOR ends inside a head" }
            var value = 0L
            repeat(size) { value = (value shl 8) or (data[offset++].toLong() and 0xFF) }
            return value
        }
    }
}
