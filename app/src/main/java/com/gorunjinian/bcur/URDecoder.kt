// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e, MIT License; see NOTICE).
// Changed for Permafrost in 2026: trimmed to what Permafrost reaches; a frame is read or refused,
// never thrown, and only a frame that is taken fixes the scan's type.

package com.gorunjinian.bcur

import com.gorunjinian.bcur.fountain.FountainDecoder
import com.gorunjinian.bcur.fountain.FountainEncoder

/**
 * UR Decoder for Uniform Resources.
 *
 * Supports:
 * - Single-part and multi-part (streaming, fountain-coded) UR decoding via [receivePart]
 *
 * Ported from https://github.com/sparrowwallet/hummingbird
 *
 * A multi-part UR may declare up to [FountainDecoder.MAX_PART_COUNT] fragments.
 */
class URDecoder {
    private val fountainDecoder = FountainDecoder()
    private var expectedType: String? = null

    var result: Result? = null
        private set

    val expectedPartCount: Int
        get() = fountainDecoder.expectedPartCount

    val processedPartsCount: Int
        get() = fountainDecoder.processedPartsCount

    val estimatedPercentComplete: Double
        get() = fountainDecoder.estimatedPercentComplete

    /**
     * Receive a UR string part (single or multi-part).
     * Returns true if the part was accepted; false for anything else, malformed input included,
     * which never throws.
     *
     * For single-part URs, [result] is set immediately after one call.
     * For multi-part URs, call repeatedly until [result] is non-null. Once a multi-part UR is under
     * way, only its parts are accepted: another type, and any single-part UR, are not.
     */
    fun receivePart(string: String): Boolean {
        try {
            if (result != null) return false

            val parsed = parse(string)
            // The type is fixed by the first part taken, not by one refused
            if (expectedType != null && expectedType != parsed.type) return false

            // Single-part UR: a scan of its own, never part of a multi-part one
            if (parsed.components.size == 1) {
                if (fountainDecoder.expectedPartCount > 0) return false
                val body = parsed.components[0]
                result = Result(ResultType.SUCCESS, decode(parsed.type, body), null)
                expectedType = parsed.type
                return true
            }

            // Multi-part UR: must have exactly 2 components (seq/fragment)
            if (parsed.components.size != 2) {
                throw UR.InvalidURException("Invalid path length")
            }

            val seq = parsed.components[0]
            val fragment = parsed.components[1]

            val matchResult = SEQUENCE_COMPONENT_REGEX.matchEntire(seq)
            if (matchResult != null) {
                val seqNum = matchResult.groupValues[1].toLong()
                val seqLen = matchResult.groupValues[2].toInt()

                val cbor = Bytewords.decode(fragment)
                val part = FountainEncoder.Part.fromCborBytes(cbor)

                if (seqNum != part.seqNum || seqLen != part.seqLen) {
                    return false
                }

                if (!fountainDecoder.receivePart(part)) {
                    return false
                }
                expectedType = parsed.type

                val decoderResult = fountainDecoder.result
                if (decoderResult != null) {
                    result = when (decoderResult.type) {
                        ResultType.SUCCESS -> Result(
                            ResultType.SUCCESS,
                            UR(parsed.type, decoderResult.data!!),
                            null
                        )
                        ResultType.FAILURE -> Result(
                            ResultType.FAILURE,
                            null,
                            decoderResult.error
                        )
                    }
                }

                return true
            } else {
                throw UR.InvalidURException("Invalid sequence component: $seq")
            }
        } catch (_: IllegalArgumentException) {
            // Every malformed input: InvalidURException, Bytewords' and the CBOR decoder's exceptions
            return false
        }
    }

    class Result(
        val type: ResultType,
        val ur: UR?,
        val error: String?
    )

    companion object {
        private val SEQUENCE_COMPONENT_REGEX = Regex("(\\d+)-(\\d+)")

        fun decode(type: String, body: String): UR {
            val cbor = Bytewords.decode(body)
            return UR(type, cbor)
        }

        internal fun parse(string: String): ParsedURString {
            // A UR is ASCII: no other letter may stand in for one (U+212A, the Kelvin sign, is a k
            // once lower-cased)
            if (string.any { it.code > 0x7F }) {
                throw UR.InvalidURException("A UR is ASCII only")
            }
            val lowered = string.lowercase()

            if (!lowered.startsWith("ur:")) {
                throw UR.InvalidURException("Invalid scheme: must start with 'ur:'")
            }

            val path = lowered.substringAfter("ur:")
            val components = path.split("/")

            if (components.size <= 1) {
                throw UR.InvalidURException("Invalid path length")
            }

            val type = components[0]
            if (!UR.isValidType(type)) {
                throw UR.InvalidURException("Invalid type: $type")
            }

            return ParsedURString(type, components.subList(1, components.size))
        }
    }

    internal class ParsedURString(
        val type: String,
        val components: List<String>
    )
}
