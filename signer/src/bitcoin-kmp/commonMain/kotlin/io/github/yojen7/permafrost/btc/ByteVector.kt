// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.secp256k1.Hex
import kotlin.jvm.JvmField

public open class ByteVector(internal val bytes: ByteArray, internal val offset: Int, private val size: Int) {
    public constructor(bytes: ByteArray) : this(bytes, 0, bytes.size)
    public constructor(input: String) : this(Hex.decode(input))

    init {
        require(offset >= 0) { "offset ($offset) must be > 0" }
        require(size >= 0) { "size ($size) must be > 0" }
        require(offset + size <= bytes.size) { "offset ($offset) + size ($size) must be <= buffer size (${bytes.size})" }
    }

    public fun size(): Int = size

    public fun isEmpty(): Boolean = size == 0

    public operator fun get(i: Int): Byte = bytes[offset + i]

    public fun take(n: Int): ByteVector = ByteVector(bytes, offset, n)

    public fun drop(n: Int): ByteVector = ByteVector(bytes, offset + n, size - n)

    public fun slice(from: Int, to: Int): ByteVector = drop(from).take(to - from)

    public operator fun plus(other: ByteVector): ByteVector = concat(other)

    public operator fun plus(other: ByteArray): ByteVector = concat(other)

    public fun concat(other: ByteArray): ByteVector = ByteVector(toByteArray() + other)

    public fun concat(other: ByteVector): ByteVector = concat(other.toByteArray())

    public fun concat(others: List<ByteVector>): ByteVector = others.fold(this) { current, next -> current.concat(next) }

    public fun contentEquals(input: ByteArray, inputOffset: Int, inputSize: Int): Boolean {
        if (size != inputSize) return false
        for (i in 0 until size) {
            if (bytes[offset + i] != input[inputOffset + i]) return false
        }
        return true
    }

    public fun contentEquals(input: ByteArray): Boolean = contentEquals(input, 0, input.size)

    public fun <T> map(f: (ByteArray, Int, Int) -> T): T = f(bytes, offset, size)

    public fun toByteArray(): ByteArray = bytes.copyOfRange(offset, offset + size)

    public fun toHex(): String = Hex.encode(bytes, offset, size)

    override fun toString(): String = toHex()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ByteVector) return false
        return contentEquals(other.bytes, other.offset, other.size)
    }

    override fun hashCode(): Int {
        var result = 1
        for (index in offset until (offset + size)) {
            result = 31 * result + bytes[index]
        }
        return result
    }

    public companion object {
        @JvmField
        public val empty: ByteVector = ByteVector(ByteArray(0))
    }
}

public class ByteVector32(bytes: ByteArray, offset: Int) : ByteVector(bytes, offset, 32) {
    public constructor(bytes: ByteArray) : this(bytes, 0)
    public constructor(input: String) : this(Hex.decode(input), 0)

    public fun reversed(): ByteVector32 = ByteVector32(toByteArray().reversedArray())

    public companion object {
        @JvmField
        public val Zeroes: ByteVector32 = ByteVector32("0000000000000000000000000000000000000000000000000000000000000000")

        @JvmField
        public val One: ByteVector32 = ByteVector32("0100000000000000000000000000000000000000000000000000000000000000")
    }
}

public class ByteVector64(bytes: ByteArray, offset: Int) : ByteVector(bytes, offset, 64) {
    public constructor(bytes: ByteArray) : this(bytes, 0)
    public constructor(input: String) : this(Hex.decode(input), 0)
}

public fun ByteArray.byteVector(): ByteVector = ByteVector(this)

public fun ByteArray.byteVector32(): ByteVector32 = ByteVector32(this)

