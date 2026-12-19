// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: moved to io.github.yojen7.permafrost.btc; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import kotlin.jvm.JvmStatic

public object SigHash {
    public const val SIGHASH_ALL: Int = 1
    public const val SIGHASH_NONE: Int = 2
    public const val SIGHASH_SINGLE: Int = 3
    public const val SIGHASH_ANYONECANPAY: Int = 0x80

    @JvmStatic
    public fun isAnyoneCanPay(sighashType: Int): Boolean = (sighashType and SIGHASH_ANYONECANPAY) != 0

    @JvmStatic
    public fun isHashSingle(sighashType: Int): Boolean = (sighashType and 0x1f) == SIGHASH_SINGLE

    @JvmStatic
    public fun isHashNone(sighashType: Int): Boolean = (sighashType and 0x1f) == SIGHASH_NONE
}

public object SigVersion {
    public const val SIGVERSION_WITNESS_V0: Int = 1
}
