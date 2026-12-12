package com.gorunjinian.bcur

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Permafrost's: the CBOR decoder reads an item only as the type it is, with a definite length that
 * ends within the data (FINDINGS.md U08-4; the audit's U08BcurLibraryTest.u08_4_*).
 */
class StrictCborTest {

    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    private fun refused(f: () -> Any) {
        assertThrows(IllegalArgumentException::class.java) { f() }
    }

    @Test
    fun anItemIsReadOnlyAsItsOwnMajorType() {
        refused { Cbor.decodeUnsignedInt(bytes(0x63, 0x70, 0x73, 0x62), 0) }   // a text string
        refused { Cbor.decodeArrayHeader(bytes(0xa3, 1, 2, 3, 4, 5, 6), 0) }   // a map
        refused { Cbor.decodeByteString(bytes(0x83, 1, 2, 3), 0) }             // an array
        refused { Cbor.decodeByteString(bytes(0x63, 0x70, 0x73, 0x62), 0) }    // a text string
        refused { Cbor.decodeByteString(bytes(0xc2, 0x41, 0x11), 0) }          // a tag
        refused { Cbor.decodeUnsignedInt(bytes(0x21), 0) }                     // -2
    }

    @Test
    fun lengthsAndCountsMustFitTheData() {
        refused { Cbor.decodeByteString(bytes(0x5b, 0, 0, 0, 1, 0, 0, 0, 3, 0x41, 0x42, 0x43), 0) }  // 2^32 + 3 bytes
        refused { Cbor.decodeByteString(bytes(0x5a, 0x80, 0, 0, 1, 0x41), 0) }                      // 2^31 + 1 bytes
        refused { Cbor.decodeByteString(bytes(0x42, 0x01), 0) }                                     // 2 bytes, 1 there
        refused { Cbor.decodeArrayHeader(bytes(0x9a, 0x80, 0, 0, 1), 0) }                           // 2^31 + 1 items
        refused { Cbor.decodeArrayHeader(bytes(0x85, 1, 2), 0) }                                    // 5 items, 2 bytes
        refused { Cbor.decodeUnsignedInt(bytes(0x19, 0x01), 0) }                                    // a head cut short
        refused { Cbor.decodeUnsignedInt(bytes(), 0) }
    }

    @Test
    fun indefiniteAndReservedLengthsAreRefused() {
        for (info in 28..31) {
            refused { Cbor.decodeUnsignedInt(bytes(info), 0) }
            refused { Cbor.decodeByteString(bytes(0x40 or info, 0x41, 0xff), 0) }
            refused { Cbor.decodeArrayHeader(bytes(0x80 or info, 0x01, 0xff), 0) }
        }
    }

    @Test
    fun unwrappingTakesExactlyOneByteString() {
        assertArrayEquals(bytes(0x11), Cbor.unwrapByteString(bytes(0x41, 0x11)))
        refused { Cbor.unwrapByteString(bytes(0x41, 0x11, 0x22, 0x33)) }
        refused { Cbor.unwrapByteString(bytes(0x41, 0x11, 0x41, 0x22)) }
        refused { UR("psbt", bytes(0x63, 0x70, 0x73, 0x62)).toBytes() }
    }

    @Test
    fun wellFormedItemsStillRead() {
        assertEquals(0xFFFF_FFFFUL to 5, Cbor.decodeUnsignedInt(bytes(0x1a, 0xff, 0xff, 0xff, 0xff), 0))
        assertEquals(ULong.MAX_VALUE to 9, Cbor.decodeUnsignedInt(bytes(0x1b, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff), 0))
        assertEquals(5 to 1, Cbor.decodeArrayHeader(bytes(0x85, 1, 2, 3, 4, 5), 0))
        // A longer head than needed is still the same value
        assertEquals(3UL to 3, Cbor.decodeUnsignedInt(bytes(0x19, 0x00, 0x03), 0))
        val (data, end) = Cbor.decodeByteString(bytes(0x59, 0x00, 0x02, 0x11, 0x22, 0x99), 0)
        assertArrayEquals(bytes(0x11, 0x22), data)
        assertEquals(5, end)
    }
}
