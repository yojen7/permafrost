// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc.crypto

import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertTrue

@ExperimentalStdlibApi
class Sha256Spec {
    val testVectors = arrayOf(
        "" to "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        "abc" to "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        "a".repeat(1_000_000) to "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0"
    )

    @Test
    fun `reference tests`() {
        testVectors.forEach { (input, expected) ->
            run {
                val digest = Digest.sha256()
                val result = ByteArray(32)
                val bin = input.encodeToByteArray()
                digest.update(bin, 0, bin.size)
                digest.doFinal(result, 0)
                assertTrue { result.contentEquals(Hex.decode(expected)) }
            }
        }
    }
}