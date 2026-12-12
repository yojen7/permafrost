// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e, MIT License; see NOTICE).
// Changed for Permafrost in 2026: trimmed to what Permafrost reaches.

package com.gorunjinian.bcur

import com.gorunjinian.bcur.fountain.FountainEncoder

/**
 * UR Encoder for Uniform Resources.
 *
 * Supports:
 * - Single-part UR: ur:<type>/<message>
 * - Multi-part UR: ur:<type>/<seqNum>-<seqLen>/<fragment>, for parts 1 to seqLen
 *
 * Ported from https://github.com/sparrowwallet/hummingbird
 */
class UREncoder(
    private val ur: UR,
    maxFragmentLen: Int,
    minFragmentLen: Int
) {
    private val fountainEncoder = FountainEncoder(
        ur.cborData,
        maxFragmentLen,
        minFragmentLen
    )

    fun isSinglePart(): Boolean = fountainEncoder.isSinglePart()

    fun nextPart(): String {
        val part = fountainEncoder.nextPart()
        return if (isSinglePart()) {
            encode(ur)
        } else {
            encodePart(ur.type, part)
        }
    }

    val seqLen: Int get() = fountainEncoder.seqLen

    companion object {
        fun encode(ur: UR): String {
            val encoded = Bytewords.encode(ur.cborData)
            return "${UR.UR_PREFIX}:${ur.type}/$encoded"
        }

        private fun encodePart(type: String, part: FountainEncoder.Part): String {
            val seq = "${part.seqNum}-${part.seqLen}"
            val body = Bytewords.encode(part.toCborBytes())
            return "${UR.UR_PREFIX}:$type/$seq/$body"
        }
    }
}
