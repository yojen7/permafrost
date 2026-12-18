// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e), MIT License; see
// NOTICE; bcur-kotlin ports it from Sparrow's hummingbird (Apache License 2.0). Changed for
// Permafrost in 2026: trimmed, made strict and rewritten.

package io.github.yojen7.permafrost.core.qr.ur

/**
 * Reads one BC-UR from the texts of scanned QR codes: a single-part UR (`ur:<type>/<bytewords>`), or
 * the parts of a fountain-coded one (`ur:<type>/<n>-<seqLen>/<bytewords>`) in any order, with
 * repeats. The first frame taken decides which UR: from then on, a frame of another type or
 * message, and a single-part UR in the middle of a multi-part one, are [Result.Ignored]. Malformed
 * text is ignored too, and never throws. Not thread-safe.
 */
class UrDecoder {

    /** What one frame did. */
    sealed interface Result {
        /** Not a frame of this UR, or no UR at all. */
        data object Ignored : Result

        /** A part of this UR, taken; more are needed ([percent]). */
        data object Taken : Result

        /** The UR is complete. Later frames are ignored. */
        class Complete(val ur: Ur) : Result

        /** The UR can't be read. Later frames are ignored. */
        data class Failed(val failure: Failure) : Result
    }

    enum class Failure {
        /** A frame declares more than [MAX_PART_COUNT] parts. */
        TOO_MANY_PARTS,

        /** The first part declares a fragment over [MAX_FRAGMENT_LEN] bytes or a message over [MAX_MESSAGE_LEN]. */
        TOO_LARGE,

        /** A part contradicts the parts taken before it. */
        CONTRADICTION,

        /** The joined message isn't the one the parts declare (CRC-32 or padding). */
        CHECKSUM,
    }

    private var type: String? = null
    private var fountain: FountainDecoder? = null
    private var done = false

    /** The part count of the UR being joined; 0 before its first part, and for a single-part UR. */
    val partCount: Int get() = fountain?.partCount ?: 0

    /** How much of the UR the parts so far determine, 0 to 99. */
    val percent: Int
        get() = fountain?.let { minOf(99, it.known * 100 / it.partCount) } ?: 0

    fun receive(text: String): Result {
        if (done) return Result.Ignored
        return try {
            read(text)
        } catch (_: IllegalArgumentException) {
            // Text, Bytewords or CBOR that is malformed
            Result.Ignored
        }
    }

    private fun read(text: String): Result {
        // A UR is ASCII: no other letter may stand in for one (U+212A, the Kelvin sign, is a k once
        // lower-cased)
        require(text.all { it.code < 0x80 }) { "A UR is ASCII only" }
        val path = text.lowercase()
        require(path.startsWith("ur:")) { "Not a UR" }
        val components = path.substring(3).split('/')
        val frameType = components[0]
        require(frameType.isNotEmpty() && frameType.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }) { "Not a UR type" }
        return when (components.size) {
            2 -> readSinglePart(frameType, components[1])
            3 -> readPart(frameType, components[1], components[2])
            else -> Result.Ignored
        }
    }

    private fun readSinglePart(frameType: String, body: String): Result {
        if (fountain != null || (type != null && type != frameType)) return Result.Ignored
        if (body.length > (MAX_MESSAGE_LEN.toLong() + 4) * 2) return Result.Ignored
        val ur = Ur(frameType, Bytewords.decode(body))
        type = frameType
        done = true
        return Result.Complete(ur)
    }

    private fun readPart(frameType: String, sequence: String, body: String): Result {
        val match = requireNotNull(SEQUENCE.matchEntire(sequence)) { "Not a part number" }
        if (type != null && type != frameType) return Result.Ignored
        val seqLen = match.groupValues[2].toLongOrNull() ?: Long.MAX_VALUE
        val active = fountain
        if (active != null && seqLen != active.partCount.toLong()) return Result.Ignored
        // Before the part is read: a count that would size the decoder past the limit fails the scan
        if (seqLen > MAX_PART_COUNT) return fail(Failure.TOO_MANY_PARTS)
        val seqNum = requireNotNull(match.groupValues[1].toLongOrNull()) { "Part number out of range" }
        val part = FountainPart.fromCbor(Bytewords.decode(body))
        if (part.seqNum != seqNum || part.seqLen.toLong() != seqLen) return Result.Ignored

        // Like an over-count first part, an over-size one fails the scan visibly; once a scan is
        // active, such a part is a foreign frame and is ignored (F-087)
        if (active == null && FountainDecoder.exceedsSizeCaps(part)) return fail(Failure.TOO_LARGE)
        val decoder = fountain ?: FountainDecoder()
        if (!decoder.receive(part)) return Result.Ignored
        fountain = decoder
        type = frameType
        return when (val outcome = decoder.result) {
            null -> Result.Taken
            is FountainDecoder.Result.Complete -> Result.Complete(Ur(frameType, outcome.message)).also { done = true }
            is FountainDecoder.Result.Failed -> fail(outcome.failure)
        }
    }

    private fun fail(failure: Failure): Result {
        done = true
        return Result.Failed(failure)
    }

    companion object {
        /**
         * The most parts a UR may declare. Scanning that many animated QR frames takes the better
         * part of an hour, and at 100 bytes a part (Sparrow's default) it is a 1 MB message.
         */
        const val MAX_PART_COUNT = 10_000

        /**
         * Maximum byte length of a single fountain fragment (above a QR v40 frame's ~2.1 KiB
         * Bytewords payload ceiling, while preventing oversized programmatic fragments).
         */
        const val MAX_FRAGMENT_LEN = 4_096

        /**
         * Maximum total CBOR message length accepted by the UR decoder (2 MiB). Bounds the fragment
         * data the rows hold (at most seqLen x fragment length, within 2 MiB + 4 KiB, by the checks
         * in FountainDecoder.start), the final assembly, and prevents 32-bit length overflow.
         *
         * It does not bound the rows' index sets: each stored row also holds a BitSet of up to
         * [MAX_PART_COUNT] bits, so a decoder at 10,000 parts can hold up to 10,000 x 10,000 / 8
         * bytes, about 12.5 MB, besides the 2 MiB of fragments (and per-row object overhead). The
         * ceiling on a decoder's memory is therefore about 15 MB.
         */
        const val MAX_MESSAGE_LEN = 2 * 1024 * 1024

        /** `<seqNum>-<seqLen>`. */
        private val SEQUENCE = Regex("([0-9]+)-([0-9]+)")
    }
}
