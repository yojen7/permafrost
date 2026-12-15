package io.github.yojen7.permafrost.domain.service.bitcoin

/**
 * Whether two entropy arrays are equal. Every byte of both is read, with zero past the end of a
 * shorter one; only the lengths decide how long the loop runs, never their contents.
 */
internal fun sameEntropy(
    entered: ByteArray,
    stored: ByteArray,
    read: (ByteArray, Int) -> Byte = { bytes, index -> if (index < bytes.size) bytes[index] else 0 },
): Boolean {
    var difference = entered.size xor stored.size
    for (index in 0 until maxOf(entered.size, stored.size)) {
        difference = difference or ((read(entered, index).toInt() xor read(stored, index).toInt()) and 0xff)
    }
    return difference == 0
}
