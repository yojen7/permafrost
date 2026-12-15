// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e), MIT License; see
// NOTICE; bcur-kotlin ports it from Sparrow's hummingbird (Apache License 2.0). Changed for
// Permafrost in 2026: trimmed and rewritten.

package io.github.yojen7.permafrost.core.qr.ur

import java.util.zip.CRC32

/** Writes bytes as BC-UR text, for QR codes. */
object UrEncoder {

    /**
     * [bytes] as a UR of [type] whose CBOR is one byte string: one single-part UR if it fits one
     * fragment of at most [maxFragmentLen] bytes, else the fountain code's parts 1 to seqLen
     * (`ur:<type>/<n>-<seqLen>/…`), its pure fragments, which a display shows in a loop. The
     * fragments are as short as that count allows, and no more than [minFragmentLen]-byte fragments
     * would make. Lower case.
     */
    fun encode(type: String, bytes: ByteArray, maxFragmentLen: Int, minFragmentLen: Int): List<String> =
        encodeCbor(type, Cbor.byteString(bytes), maxFragmentLen, minFragmentLen)

    /** As [encode], for a UR whose CBOR is [message] as it stands: one whole CBOR item of the type's own shape. */
    fun encodeCbor(type: String, message: ByteArray, maxFragmentLen: Int, minFragmentLen: Int): List<String> {
        val fragments = Fountain.fragments(message, Fountain.fragmentLength(message.size, minFragmentLen, maxFragmentLen))
        if (fragments.size == 1) return listOf(single(type, message))
        val checksum = CRC32().apply { update(message) }.value
        return fragments.mapIndexed { i, fragment ->
            val part = FountainPart(i + 1L, fragments.size, message.size, checksum, fragment)
            "ur:$type/${i + 1}-${fragments.size}/" + Bytewords.encode(part.toCbor())
        }
    }

    /** [message], one whole CBOR item, as the one single-part UR of [type], whatever its length. Lower case. */
    fun single(type: String, message: ByteArray): String = "ur:$type/" + Bytewords.encode(message)
}
