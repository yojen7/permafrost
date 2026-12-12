// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e, MIT License; see NOTICE).
// Changed for Permafrost in 2026: trimmed to what Permafrost reaches; InvalidURException is an
// IllegalArgumentException, as all malformed input is.

package com.gorunjinian.bcur

/**
 * Uniform Resource (UR) representation.
 *
 * Based on BCR-2020-005 specification:
 * - URI scheme: "ur:<type>/<data>" for single-part
 * - URI scheme: "ur:<type>/<seq>/<fragment>" for multi-part
 * - Data is CBOR encoded and then Bytewords encoded
 *
 * Ported from https://github.com/sparrowwallet/hummingbird
 */
class UR(
    val type: String,
    val cborData: ByteArray
) {
    init {
        require(isValidType(type)) { "Invalid UR type: $type" }
    }

    companion object {
        const val UR_PREFIX = "ur"

        fun isValidType(type: String): Boolean {
            if (type.isEmpty()) return false
            return type.all { c ->
                c in 'a'..'z' || c in '0'..'9' || c == '-'
            }
        }

        /**
         * Create a UR from raw bytes by wrapping in a CBOR byte string.
         */
        fun fromBytes(data: ByteArray, type: String): UR {
            val cborData = Cbor.encodeByteString(data)
            return UR(type, cborData)
        }
    }

    /**
     * Extract the raw bytes from the CBOR payload.
     */
    fun toBytes(): ByteArray {
        return Cbor.unwrapByteString(cborData)
    }

    class InvalidURException(message: String) : IllegalArgumentException(message)
}
