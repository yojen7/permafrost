package io.github.yojen7.permafrost.domain.service.bitcoin

/** Outcome of checking entered seed words against the active wallet's stored entropy. */
enum class PaperBackupResult { MATCH, MISMATCH, UNAVAILABLE }

/**
 * Whether two entropy arrays are equal. Every index up to `maxOf(32, entered.size, stored.size)`
 * is scanned in both arrays (with zero past the end of a shorter one), so neither the byte values
 * nor a standard BIP-39 stored length (16..32 bytes) changes the loop count.
 */
internal fun sameEntropy(entered: ByteArray, stored: ByteArray): Boolean =
    sameEntropy(entered, stored) { bytes, index -> if (index < bytes.size) bytes[index] else 0 }

/** Inline test seam that observes every read without placing a function object on the production path. */
internal inline fun sameEntropy(
    entered: ByteArray,
    stored: ByteArray,
    read: (ByteArray, Int) -> Byte,
): Boolean {
    var difference = entered.size xor stored.size
    for (index in 0 until maxOf(32, entered.size, stored.size)) {
        difference = difference or ((read(entered, index).toInt() xor read(stored, index).toInt()) and 0xff)
    }
    return difference == 0
}
