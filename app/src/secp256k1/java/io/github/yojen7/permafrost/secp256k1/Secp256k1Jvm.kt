// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost by yojen7, 2026, from secp256k1-kmp 0.26.0 (commit 9f6c8564):
// getSecpk256k1 is a plain function, no longer the `actual` of a multiplatform `expect`, and it
// loads the library itself. The loaders it used to try are gone: Secp256k1JniAndroidLoader, found
// by reflection, and the desktop loader behind it (Secp256k1JniJvmLoader and OSInfo, which ran
// `uname` and loaded a library extracted from the jar into a temporary directory).

// Modified for Permafrost: moved to io.github.yojen7.permafrost.secp256k1; see ABSORBED.md

package io.github.yojen7.permafrost.secp256k1

/**
 * Loads libsecp256k1-jni, the library the app builds from src/secp256k1 and packages, and nothing
 * else: there is no second place to look. A library that can't be loaded is an
 * [UnsatisfiedLinkError] at the first use of [Secp256k1]. (JVM unit tests find their build of the
 * same sources through java.library.path.)
 */
internal fun getSecpk256k1(): Secp256k1 {
    System.loadLibrary("secp256k1-jni")
    return Secp256k1Jni
}
