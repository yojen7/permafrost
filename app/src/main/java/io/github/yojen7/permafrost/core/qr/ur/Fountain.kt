// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e), MIT License; see
// NOTICE; bcur-kotlin ports these from Sparrow's hummingbird (Apache License 2.0) and xoshiro256**
// (public domain). Changed for Permafrost in 2026: trimmed, made strict and rewritten. The choice of
// fragments is computed exactly as hummingbird does, to the floating-point operation, or a decoder
// would mix the wrong fragments.

package io.github.yojen7.permafrost.core.qr.ur

import java.security.MessageDigest

/**
 * One part of a fountain-coded message (BCR-2020-005), the CBOR array
 * `[seqNum, seqLen, messageLen, checksum, data]`: part [seqNum] of a message of [messageLen] bytes in
 * [seqLen] fragments whose CRC-32 is [checksum], [data] the XOR of the fragments it mixes.
 */
internal class FountainPart(val seqNum: Long, val seqLen: Int, val messageLen: Int, val checksum: Long, val data: ByteArray) {

    fun toCbor(): ByteArray = Cbor.head(Cbor.ARRAY, 5) + Cbor.head(Cbor.UNSIGNED, seqNum) +
        Cbor.head(Cbor.UNSIGNED, seqLen.toLong()) + Cbor.head(Cbor.UNSIGNED, messageLen.toLong()) +
        Cbor.head(Cbor.UNSIGNED, checksum) + Cbor.byteString(data)

    companion object {
        private const val UINT32_MAX = 0xFFFF_FFFFL

        /**
         * The part [cbor] holds: an array of exactly five items, four unsigned integers (seqNum and
         * checksum within 32 bits, seqLen and messageLen within an Int) and a byte string, and nothing
         * after it.
         */
        fun fromCbor(cbor: ByteArray): FountainPart = Cbor.Reader(cbor).run {
            require(arrayHeader() == 5) { "A fountain part is an array of 5 items" }
            FountainPart(
                seqNum = unsigned(UINT32_MAX),
                seqLen = unsigned(Int.MAX_VALUE.toLong()).toInt(),
                messageLen = unsigned(Int.MAX_VALUE.toLong()).toInt(),
                checksum = unsigned(UINT32_MAX),
                data = byteString(),
            ).also { end() }
        }
    }
}

internal object Fountain {

    /**
     * The fragment length for a message of [messageLen] bytes: the length of the fewest fragments, at
     * most [maxFragmentLen] each, and no more fragments than [minFragmentLen]-byte ones would make.
     */
    fun fragmentLength(messageLen: Int, minFragmentLen: Int, maxFragmentLen: Int): Int {
        // A zero minimum divided by zero below: the caller's mistake, said as one
        require(minFragmentLen > 0 && maxFragmentLen > 0) { "Fragment lengths must be positive" }
        val maxFragmentCount = maxOf(1, messageLen / minFragmentLen)
        var fragmentLen = 0
        for (fragmentCount in 1..maxFragmentCount) {
            fragmentLen = (messageLen + fragmentCount - 1) / fragmentCount
            if (fragmentLen <= maxFragmentLen) break
        }
        return fragmentLen
    }

    /** [message] in fragments of [fragmentLen] bytes, the last padded with zeros. */
    fun fragments(message: ByteArray, fragmentLen: Int): List<ByteArray> =
        List((message.size + fragmentLen - 1) / fragmentLen) { i ->
            ByteArray(fragmentLen).also { message.copyInto(it, 0, i * fragmentLen, minOf(message.size, (i + 1) * fragmentLen)) }
        }
}

/**
 * Which fragments each part of a [seqLen]-fragment message mixes (BCR-2020-005's chooseFragments):
 * parts 1 to [seqLen] are fragments 0 to seqLen - 1 alone; a later part takes a degree from a
 * sampler weighted 1/k for k fragments, then that many fragments of a shuffle, both from xoshiro256**
 * seeded with the SHA-256 of the part number and the message's checksum. The sampler is built once
 * for the message.
 */
internal class FragmentChooser(private val seqLen: Int) {
    private val degrees = AliasSampler(DoubleArray(seqLen) { 1.0 / (it + 1) })

    /** The fragments part [seqNum] mixes, in the order the shuffle takes them. */
    fun choose(seqNum: Long, checksum: Long): IntArray {
        if (seqNum <= seqLen) return intArrayOf((seqNum - 1).toInt())
        val seed = ByteArray(8) { i -> ((if (i < 4) seqNum else checksum) shr (24 - 8 * (i % 4))).toByte() }
        val rng = Xoshiro256StarStar(seed)
        return shuffled(rng, seqLen, degrees.next(rng) + 1)
    }

    companion object {
        /**
         * The first [count] of 0 until [n] as hummingbird shuffles them: each a pick among those left,
         * which keep their order. The picks after [count] would draw on [rng] without changing these.
         */
        fun shuffled(rng: Xoshiro256StarStar, n: Int, count: Int): IntArray {
            val remaining = IntArray(n) { it }
            var size = n
            return IntArray(count) {
                val i = rng.nextInt(size)
                remaining[i].also {
                    remaining.copyInto(remaining, i, i + 1, size)
                    size--
                }
            }
        }
    }
}

/**
 * Samples 0 until weights.size in proportion to [weights]: Walker-Vose alias tables (Keith Schwarz,
 * 2011), built as hummingbird's RandomSampler builds them, in the same order of floating-point
 * operations, and drawn the same way.
 */
internal class AliasSampler(weights: DoubleArray) {
    private val n = weights.size
    private val probs = DoubleArray(n)
    private val aliases = IntArray(n)

    init {
        val sum = weights.sum()
        val normalized = DoubleArray(n) { weights[it] / sum * n }
        val small = ArrayDeque<Int>()
        val large = ArrayDeque<Int>()
        for (i in n - 1 downTo 0) {
            if (normalized[i] < 1.0) small.addLast(i) else large.addLast(i)
        }
        while (small.isNotEmpty() && large.isNotEmpty()) {
            val a = small.removeLast()
            val g = large.removeLast()
            probs[a] = normalized[a]
            aliases[a] = g
            normalized[g] = (normalized[g] + normalized[a]) - 1.0
            if (normalized[g] < 1.0) small.addLast(g) else large.addLast(g)
        }
        while (large.isNotEmpty()) probs[large.removeLast()] = 1.0
        while (small.isNotEmpty()) probs[small.removeLast()] = 1.0
    }

    fun next(rng: Xoshiro256StarStar): Int {
        val r1 = rng.nextDouble()
        val r2 = rng.nextDouble()
        val i = (n.toDouble() * r1).toInt()
        return if (r2 < probs[i]) i else aliases[i]
    }
}

/** xoshiro256** (Blackman and Vigna, public domain), seeded as BC-UR seeds it: the SHA-256 of [seed]. */
internal class Xoshiro256StarStar(seed: ByteArray) {
    private var s0: Long
    private var s1: Long
    private var s2: Long
    private var s3: Long

    init {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed)
        fun word(i: Int) = (0 until 8).fold(0L) { v, n -> (v shl 8) or (digest[8 * i + n].toLong() and 0xFF) }
        s0 = word(0); s1 = word(1); s2 = word(2); s3 = word(3)
    }

    fun nextLong(): Long {
        val result = (s1 * 5).rotateLeft(7) * 9
        val t = s1 shl 17
        s2 = s2 xor s0
        s3 = s3 xor s1
        s1 = s1 xor s2
        s0 = s0 xor s3
        s2 = s2 xor t
        s3 = s3.rotateLeft(45)
        return result
    }

    /** In [0, 1): the top 53 bits. */
    fun nextDouble(): Double = (nextLong() ushr 11) * 1.1102230246251565e-16

    /** In [0, [count]), as hummingbird's nextInt(0, count). */
    fun nextInt(count: Int): Int = (nextDouble() * count).toInt()
}
