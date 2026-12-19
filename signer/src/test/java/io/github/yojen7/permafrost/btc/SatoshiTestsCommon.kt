// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md
package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals

class SatoshiTestsCommon {

    @Test
    fun `numeric operations`() {
        assertEquals(Satoshi(-20), -Satoshi(20))
        assertEquals(Satoshi(30) + Satoshi(20) * 2 + Satoshi(50) / 2 - Satoshi(5), 90.sat())
        assertEquals(100.sat().max(101.sat()), 101.sat())
        assertEquals(100.sat().min(101.sat()), 100.sat())
    }

}