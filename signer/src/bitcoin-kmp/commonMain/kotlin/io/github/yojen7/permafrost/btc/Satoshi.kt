// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

public data class Satoshi(val sat: Long) {
    public fun toLong(): Long = sat

    public fun toULong(): ULong = sat.toULong()
    override fun toString(): String = "$sat sat"

    public companion object {
        public const val COIN: Long = 100_000_000L
        public val MAX_MONEY: Satoshi = Satoshi(21_000_000L * COIN)
    }
}

public fun Long.toSatoshi(): Satoshi = Satoshi(this)
public fun Int.sat(): Satoshi = Satoshi(this.toLong())
public fun Int.toSatoshi(): Satoshi = Satoshi(this.toLong())
