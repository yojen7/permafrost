// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc.crypto

import java.security.MessageDigest

internal class HmacBuffers(digestSize: Int, blockSize: Int) {
    val key = ByteArray(blockSize)
    val pad = ByteArray(blockSize)
    val inner = ByteArray(digestSize)
    val out = ByteArray(digestSize)
}

public fun hmac(digest: String, key: ByteArray, data: ByteArray, blockSize: Int): ByteArray {
    val md = MessageDigest.getInstance(digest)
    return hmac(md, key, data, blockSize, HmacBuffers(md.digestLength, blockSize))
}

internal fun hmac(md: MessageDigest, key: ByteArray, data: ByteArray, blockSize: Int, buffers: HmacBuffers): ByteArray {
    val h = md.digestLength
    try {
        if (key.size > blockSize) {
            md.update(key)
            md.digest(buffers.key, 0, h)
        } else {
            key.copyInto(buffers.key)
        }
        for (i in 0 until blockSize) buffers.pad[i] = (buffers.key[i].toInt() xor 0x36).toByte()
        md.update(buffers.pad)
        md.update(data)
        md.digest(buffers.inner, 0, h)
        for (i in 0 until blockSize) buffers.pad[i] = (buffers.key[i].toInt() xor 0x5c).toByte()
        md.update(buffers.pad)
        md.update(buffers.inner)
        md.digest(buffers.out, 0, h)
        return buffers.out
    } catch (e: Throwable) {
        buffers.out.fill(0)
        throw e
    } finally {
        buffers.key.fill(0)
        buffers.pad.fill(0)
        buffers.inner.fill(0)
        md.reset()
    }
}

public fun Digest.hmac(key: ByteArray, data: ByteArray, blockSize: Int): ByteArray =
    hmac(getAlgorithmName(), key, data, blockSize)
