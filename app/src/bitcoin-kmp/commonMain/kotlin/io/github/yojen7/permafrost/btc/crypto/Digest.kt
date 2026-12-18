// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc.crypto

import java.security.MessageDigest
import kotlin.jvm.JvmStatic

public interface Digest {
    public fun getAlgorithmName(): String

    public fun getDigestSize(): Int

    public fun update(input: Byte)

    public fun update(input: ByteArray, inputOffset: Int, len: Int)

    /** Writes the final digest into [out] at [outOffset] and leaves the digest reset. */
    public fun doFinal(out: ByteArray, outOffset: Int): Int

    public fun reset()

    public fun hash(input: ByteArray, inputOffset: Int, len: Int): ByteArray {
        reset()
        update(input, inputOffset, len)
        val output = ByteArray(getDigestSize())
        doFinal(output, 0)
        return output
    }

    public fun hash(input: ByteArray): ByteArray = hash(input, 0, input.size)

    public companion object {
        @JvmStatic public fun sha1(): Digest = Sha1()
        @JvmStatic public fun sha256(): Digest = Sha256()
        @JvmStatic public fun sha512(): Digest = Sha512()
        @JvmStatic public fun ripemd160(): Digest = Ripemd160()
    }
}

internal class DigestJvm(algorithmName: String) : Digest {

    private val digest = MessageDigest.getInstance(algorithmName)

    override fun getAlgorithmName(): String = digest.algorithm

    override fun getDigestSize(): Int = digest.digestLength

    override fun update(input: Byte): Unit = digest.update(input)

    override fun update(input: ByteArray, inputOffset: Int, len: Int): Unit = digest.update(input, inputOffset, len)

    override fun doFinal(out: ByteArray, outOffset: Int): Int = digest.digest(out, outOffset, out.size - outOffset)

    override fun reset(): Unit = digest.reset()
}

internal fun Sha1(): Digest = DigestJvm("SHA-1")
internal fun Sha256(): Digest = DigestJvm("SHA-256")
internal fun Sha512(): Digest = DigestJvm("SHA-512")
