// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0

// Modified for Permafrost: moved to io.github.yojen7.permafrost.secp256k1; see ABSORBED.md

package io.github.yojen7.permafrost.secp256k1

/** Loads libsecp256k1-jni and nothing else; if it can't be loaded, the first use of [Secp256k1] throws [UnsatisfiedLinkError]. */
internal fun getSecpk256k1(): Secp256k1 {
    System.loadLibrary("secp256k1-jni")
    return Secp256k1Jni
}
