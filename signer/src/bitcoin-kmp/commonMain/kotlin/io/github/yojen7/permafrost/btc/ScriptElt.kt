// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic

public sealed class ScriptElt {
    public abstract val code: Int

    public fun pushSize(): Int? = when {
        this is OP_PUSHDATA && OP_PUSHDATA.isMinimal(this.data, this.opCode) -> this.data.size()
        else -> null
    }
}

// @formatter:off
public data object OP_0 : ScriptElt() {
    override val code: Int get() = 0x00
}
public data object OP_PUSHDATA1 : ScriptElt() {
    override val code: Int get() = 0x4c
}
public data object OP_PUSHDATA2 : ScriptElt() {
    override val code: Int get() = 0x4d
}
public data object OP_PUSHDATA4 : ScriptElt() {
    override val code: Int get() = 0x4e
}
public data object OP_1 : ScriptElt() {
    override val code: Int get() = 0x51
}
public data object OP_2 : ScriptElt() {
    override val code: Int get() = 0x52
}
public data object OP_3 : ScriptElt() {
    override val code: Int get() = 0x53
}
public data object OP_4 : ScriptElt() {
    override val code: Int get() = 0x54
}
public data object OP_5 : ScriptElt() {
    override val code: Int get() = 0x55
}
public data object OP_6 : ScriptElt() {
    override val code: Int get() = 0x56
}
public data object OP_7 : ScriptElt() {
    override val code: Int get() = 0x57
}
public data object OP_8 : ScriptElt() {
    override val code: Int get() = 0x58
}
public data object OP_9 : ScriptElt() {
    override val code: Int get() = 0x59
}
public data object OP_10 : ScriptElt() {
    override val code: Int get() = 0x5a
}
public data object OP_11 : ScriptElt() {
    override val code: Int get() = 0x5b
}
public data object OP_12 : ScriptElt() {
    override val code: Int get() = 0x5c
}
public data object OP_13 : ScriptElt() {
    override val code: Int get() = 0x5d
}
public data object OP_14 : ScriptElt() {
    override val code: Int get() = 0x5e
}
public data object OP_15 : ScriptElt() {
    override val code: Int get() = 0x5f
}
public data object OP_16 : ScriptElt() {
    override val code: Int get() = 0x60
}
public data object OP_DUP : ScriptElt() {
    override val code: Int get() = 0x76
}
public data object OP_EQUAL : ScriptElt() {
    override val code: Int get() = 0x87
}
public data object OP_EQUALVERIFY : ScriptElt() {
    override val code: Int get() = 0x88
}
public data object OP_HASH160 : ScriptElt() {
    override val code: Int get() = 0xa9
}
public data object OP_CHECKSIG : ScriptElt() {
    override val code: Int get() = 0xac
}
// @formatter:on

public data class OP_PUSHDATA(@JvmField val data: ByteVector, @JvmField val opCode: Int) : ScriptElt() {
    init {
        require(opCode in 0 .. OP_PUSHDATA1.code || opCode == OP_PUSHDATA2.code || opCode == OP_PUSHDATA4.code)
    }

    override val code: Int get() = opCode

    public constructor(data: ByteArray, code: Int) : this(data.byteVector(), code)

    public constructor(data: ByteArray) : this(data, codeFromDataLength(data.count()))

    public constructor(data: ByteVector) : this(data, codeFromDataLength(data.size()))

    public constructor(data: ByteVector32) : this(data, codeFromDataLength(data.size()))

    public constructor(publicKey: PublicKey) : this(publicKey.value)


    public companion object {
        @JvmStatic
        public fun codeFromDataLength(size: Int): Int = when {
            size < OP_PUSHDATA1.code -> size
            size <= 0xff -> OP_PUSHDATA1.code
            size <= 0xffff -> OP_PUSHDATA2.code
            else -> OP_PUSHDATA4.code
        }

        @JvmStatic
        public fun isMinimal(data: ByteVector, code: Int): Boolean {
            require(code >= 0 && code <= OP_PUSHDATA4.code)
            return when {
                data.isEmpty() -> code == OP_0.code
                data.size() == 1 && data[0] >= 1 && data[0] <= 16 -> false
                data.size() == 1 && data[0] == 0x81.toByte() -> false
                data.size() <= 75 -> code == data.size()
                data.size() <= 255 -> code == OP_PUSHDATA1.code
                data.size() <= 65535 -> code == OP_PUSHDATA2.code
                else -> true
            }
        }
    }
}

public data class OP_INVALID(override val code: Int) : ScriptElt()

/** The opcodes the app's templates use. Any other is an [OP_INVALID] of its code, written back as it was read. */
public object ScriptEltMapping {
    @JvmField
    public val code2elt: Map<Int, ScriptElt> = listOf(
        OP_0,
        OP_PUSHDATA1,
        OP_PUSHDATA2,
        OP_PUSHDATA4,
        OP_1,
        OP_2,
        OP_3,
        OP_4,
        OP_5,
        OP_6,
        OP_7,
        OP_8,
        OP_9,
        OP_10,
        OP_11,
        OP_12,
        OP_13,
        OP_14,
        OP_15,
        OP_16,
        OP_DUP,
        OP_EQUAL,
        OP_EQUALVERIFY,
        OP_HASH160,
        OP_CHECKSIG
    ).associateBy { it.code }
}
