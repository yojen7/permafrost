/*
 * Copyright 2020 ACINQ SAS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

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
