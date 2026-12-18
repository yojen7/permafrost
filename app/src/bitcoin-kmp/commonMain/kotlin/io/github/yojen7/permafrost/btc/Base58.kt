// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.crypto.Pack
import kotlin.jvm.JvmStatic

public object Base58 {
    public object Prefix {
        public const val PubkeyAddress: Byte = 0.toByte()
        public const val ScriptAddress: Byte = 5.toByte()
        public const val SecretKey: Byte = 128.toByte()
        public const val PubkeyAddressTestnet: Byte = 111.toByte()
        public const val ScriptAddressTestnet: Byte = 196.toByte()
        public const val SecretKeyTestnet: Byte = 239.toByte()
    }

    private const val pszBase58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"

    private val mapBase58 = intArrayOf(
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, 0, 1, 2, 3, 4, 5, 6, 7, 8, -1, -1, -1, -1, -1, -1,
        -1, 9, 10, 11, 12, 13, 14, 15, 16, -1, 17, 18, 19, 20, 21, -1,
        22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, -1, -1, -1, -1, -1,
        -1, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, -1, 44, 45, 46,
        47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1
    )

    @JvmStatic
    public fun encode(input: ByteArray): String {
        // Skip & count leading zeroes.
        var zeroes = 0
        var length = 0
        var begin = 0
        val end = input.size
        while (begin != end && input[begin] == 0.toByte()) {
            begin++
            zeroes++
        }
        // Allocate enough space in big-endian base58 representation.
        val size = (end - begin) * 138 / 100 + 1 // log(256) / log(58), rounded up.
        val b58 = ByteArray(size)
        // Process the bytes.
        while (begin != end) {
            var carry = input[begin].toInt() and 0xff
            // Apply "b58 = b58 * 256 + ch".
            var it = b58.size - 1
            var i = 0
            while ((carry != 0 || i < length) && (it >= 0)) {
                carry += 256 * b58[it]
                b58[it] = (carry % 58).toByte()
                carry /= 58
                i++
                it--
            }
            length = i
            begin++
        }
        // Skip leading zeroes in base58 result.
        var it = size - length
        while (it != b58.size && b58[it] == 0.toByte()) {
            it++
        }
        // Translate the result into a string.
        val str = StringBuilder()
        repeat(zeroes) { str.append('1') }
        while (it < b58.size) {
            str.append(pszBase58[b58[it].toInt()])
            it++
        }
        return str.toString()
    }

    @JvmStatic
    public fun decode(input: String): ByteArray {
        // Skip leading spaces.
        var psz = 0
        while (psz < input.length && input[psz].isWhitespace()) {
            psz++
        }
        // Skip and count leading '1's.
        var zeroes = 0
        var length = 0
        while (psz < input.length && input[psz] == '1') {
            zeroes++
            psz++
        }
        // Allocate enough space in big-endian base256 representation.
        val size = (input.length - psz) * 733 / 1000 + 1 // log(58) / log(256), rounded up.
        val b256 = ByteArray(size)
        // Process the characters.
        while (psz < input.length && !input[psz].isWhitespace()) {
            // Decode base58 character
            val code = input[psz].code
            require(code < mapBase58.size)
            var carry = mapBase58[code]
            require(carry != -1)
            var i = 0
            var it = b256.size - 1
            while ((carry != 0 || i < length) && (it >= 0)) {
                carry += 58 * (b256[it].toInt() and 0xff)
                b256[it] = (carry % 256).toByte()
                carry /= 256
                it--
                i++
            }
            length = i
            psz++
        }
        // Skip trailing spaces.
        while (psz < input.length && input[psz].isWhitespace()) psz++
        require(psz == input.length)
        // Skip leading zeroes in b256.
        var it = size - length
        val output = ByteArray(zeroes + b256.size - it)
        while (it < b256.size) {
            output[zeroes] = b256[it]
            zeroes++
            it++
        }
        return output
    }
}

/**
 * Base58Check (https://en.bitcoin.it/wiki/Base58Check_encoding): a prefix (usually one byte) and a checksum, so the
 * encoded data identifies itself and corruption in transit is detected.
 */
public object Base58Check {

    @JvmStatic
    public fun checksum(data: ByteArray): ByteArray = Crypto.hash256(data).copyOf(4)

    @JvmStatic
    public fun encode(prefix: Int, data: ByteArray): String = encode(Pack.writeInt32BE(prefix), data)

    /** Encodes [data] in Base58Check with a one-byte [prefix]. */
    @JvmStatic
    public fun encode(prefix: Byte, data: ByteArray): String = encode(arrayOf(prefix).toByteArray(), data)

    @JvmStatic
    public fun encode(prefix: Byte, data: ByteVector): String = encode(arrayOf(prefix).toByteArray(), data.toByteArray())

    /** Encodes [data] in Base58Check with a multi-byte [prefix] (as used with BIP32 extended keys). */
    @JvmStatic
    public fun encode(prefix: ByteArray, data: ByteArray): String {
        val prefixAndData = prefix + data
        return Base58.encode(prefixAndData + checksum(prefixAndData))
    }

    /** Returns (prefix, data) for a one-byte prefix. @throws RuntimeException if the checksum does not verify. */
    @JvmStatic
    public fun decode(encoded: String): Pair<Byte, ByteArray> {
        val raw = Base58.decode(encoded)
        val versionAndHash = raw.dropLast(4).toByteArray()
        val checksum = raw.takeLast(4).toByteArray()
        require(checksum.contentEquals(checksum(versionAndHash))) { "invalid Base58Check data $encoded" }
        return Pair(versionAndHash[0], versionAndHash.drop(1).toByteArray())
    }

    /** Returns (prefix, data) for an integer prefix. @throws IllegalArgumentException if the checksum does not verify. */
    @JvmStatic
    public fun decodeWithIntPrefix(encoded: String): Pair<Int, ByteArray> {
        val (prefix, data) = decodeWithPrefixLen(encoded, 4)
        return Pair(Pack.int32BE(prefix), data)
    }

    /** Returns (prefix, data) for a multi-byte prefix. @throws IllegalArgumentException if the checksum does not verify. */
    @JvmStatic
    public fun decodeWithPrefixLen(encoded: String, prefixLen: Int): Pair<ByteArray, ByteArray> {
        val raw = Base58.decode(encoded)
        val versionAndHash = raw.dropLast(4).toByteArray()
        val checksum = raw.takeLast(4).toByteArray()
        require(checksum.contentEquals(checksum(versionAndHash))) { "invalid Base58Check data $encoded" }
        return Pair(versionAndHash.take(prefixLen).toByteArray(), versionAndHash.drop(prefixLen).toByteArray())
    }
}