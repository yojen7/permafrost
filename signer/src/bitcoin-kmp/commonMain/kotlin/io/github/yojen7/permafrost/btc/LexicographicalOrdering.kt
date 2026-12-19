// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to the key ordering and moved to io.github.yojen7.permafrost.btc; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import kotlin.jvm.JvmStatic

/** Unsigned byte-wise order of keys. It sets the order of the key entries in a PSBT the app writes. */
public object LexicographicalOrdering {
    private fun isLessThan(a: ByteArray, b: ByteArray): Boolean {
        val len = minOf(a.size, b.size)
        for (i in 0 until len) {
            val ai = a[i].toInt() and 0xff
            val bi = b[i].toInt() and 0xff
            if (ai != bi) return ai < bi
        }
        return a.size < b.size
    }

    @JvmStatic
    public fun compare(a: PublicKey, b: PublicKey): Int = if (a == b) 0 else if (isLessThan(a.value.toByteArray(), b.value.toByteArray())) -1 else 1

    @JvmStatic
    public fun compare(a: XonlyPublicKey, b: XonlyPublicKey): Int = if (a == b) 0 else if (isLessThan(a.value.toByteArray(), b.value.toByteArray())) -1 else 1
}
