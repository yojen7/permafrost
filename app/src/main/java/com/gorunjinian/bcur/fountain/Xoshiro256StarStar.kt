// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e, MIT License; see NOTICE).
// Changed for Permafrost in 2026: trimmed to what Permafrost reaches.

package com.gorunjinian.bcur.fountain

import com.gorunjinian.bcur.SHA256

/**
 * Xoshiro256** PRNG implementation for Fountain Code.
 *
 * This deterministic RNG is required for Fountain Code to ensure
 * encoder and decoder use the same random sequence.
 *
 * Based on: http://xoshiro.di.unimi.it/xoshiro256starstar.c
 * Public domain implementation.
 *
 * Ported from https://github.com/sparrowwallet/hummingbird
 */
class Xoshiro256StarStar {
    private var s0: Long = 0
    private var s1: Long = 0
    private var s2: Long = 0
    private var s3: Long = 0

    constructor(seed: ByteArray) {
        val digestBytes = SHA256.hash(seed)
        val s = LongArray(4)

        for (i in 0 until 4) {
            val offset = i * 8
            var v = 0L
            for (n in 0 until 8) {
                v = v shl 8
                v = v or (digestBytes[offset + n].toLong() and 0xFF)
            }
            s[i] = v
        }

        setState(s[0], s[1], s[2], s[3])
    }

    fun setState(s0: Long, s1: Long, s2: Long, s3: Long) {
        require(!(s0 == 0L && s1 == 0L && s2 == 0L && s3 == 0L)) {
            "xoshiro256** state cannot be all zeroes"
        }
        this.s0 = s0
        this.s1 = s1
        this.s2 = s2
        this.s3 = s3
    }

    fun nextLong(): Long {
        val result = rotl(s1 * 5, 7) * 9

        val t = s1 shl 17

        s2 = s2 xor s0
        s3 = s3 xor s1
        s1 = s1 xor s2
        s0 = s0 xor s3

        s2 = s2 xor t

        s3 = rotl(s3, 45)

        return result
    }

    fun nextDouble(): Double {
        return (nextLong() ushr 11) * 1.1102230246251565e-16
    }

    fun nextInt(lowerBound: Int, count: Int): Int {
        val next = nextDouble()
        return (next * count).toInt() + lowerBound
    }

    companion object {
        private fun rotl(x: Long, k: Int): Long {
            return (x shl k) or (x ushr (64 - k))
        }
    }
}
