// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.LexicographicalOrdering.compare
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals

class LexicographicalOrderingTestsCommon {

    @Test
    fun `sort public keys`() {
        val pk1 = PublicKey.fromHex("0230d54fd0dd420a6e5f8d3624f5f3482cae350f79d5f0753bf5beef9c2d91af3c")
        val pk2 = PublicKey.fromHex("0230d54fd0dd420a6e5f8d3624f5f3482cae350f79d5f0753bf5beef9c2d91af3d")
        val pk3 = PublicKey.fromHex("0330d54fd0dd420a6e5f8d3624f5f3482cae350f79d5f0753bf5beef9c2d91af3c")
        val pk4 = PublicKey.fromHex("03a1af804ac108a8a51782198c2d034b28bf90c8803f5a53f76276fa69a4eae77f")
        assertEquals(0, compare(pk1, pk1))
        assertEquals(-1, compare(pk1, pk2))
        assertEquals(1, compare(pk3, pk2))
        assertEquals(-1, compare(pk2, pk3))
        assertEquals(-1, compare(pk3, pk4))

        val sorted = listOf(pk3, pk2, pk1, pk4).sortedWith { a, b -> compare(a, b) }
        assertEquals(listOf(pk1, pk2, pk3, pk4), sorted)
    }

}