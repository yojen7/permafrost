package io.github.yojen7.permafrost.core.qr.ur

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Permafrost's: the CBOR decoder reads an item only as the type it is, with a definite length that
 * ends within the data (FINDINGS.md U08-4; the audit's U08BcurLibraryTest.u08_4_*).
 */
class StrictCborTest {

    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    private fun refused(f: () -> Any) {
        assertThrows(IllegalArgumentException::class.java) { f().let { } }
    }

    private fun reader(vararg b: Int) = Cbor.Reader(bytes(*b))

    @Test
    fun anItemIsReadOnlyAsItsOwnMajorType() {
        refused { reader(0x63, 0x70, 0x73, 0x62).unsigned(Long.MAX_VALUE) }   // a text string
        refused { reader(0xa3, 1, 2, 3, 4, 5, 6).arrayHeader() }              // a map
        refused { reader(0x83, 1, 2, 3).byteString() }                        // an array
        refused { reader(0x63, 0x70, 0x73, 0x62).byteString() }               // a text string
        refused { reader(0xc2, 0x41, 0x11).byteString() }                     // a tag
        refused { reader(0x21).unsigned(Long.MAX_VALUE) }                     // -2
    }

    @Test
    fun lengthsAndCountsMustFitTheData() {
        refused { reader(0x5b, 0, 0, 0, 1, 0, 0, 0, 3, 0x41, 0x42, 0x43).byteString() }  // 2^32 + 3 bytes
        refused { reader(0x5a, 0x80, 0, 0, 1, 0x41).byteString() }                     // 2^31 + 1 bytes
        refused { reader(0x42, 0x01).byteString() }                                    // 2 bytes, 1 there
        refused { reader(0x9a, 0x80, 0, 0, 1).arrayHeader() }                          // 2^31 + 1 items
        refused { reader(0x85, 1, 2).arrayHeader() }                                   // 5 items, 2 bytes
        refused { reader(0x19, 0x01).unsigned(Long.MAX_VALUE) }                        // a head cut short
        refused { reader().unsigned(Long.MAX_VALUE) }
        refused { reader(0x1a, 0xff, 0xff, 0xff, 0xff).unsigned(0xFFFF_FFFEL) }        // over the field's range
        refused { reader(0x1b, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff).unsigned(Long.MAX_VALUE) }
    }

    @Test
    fun indefiniteAndReservedLengthsAreRefused() {
        for (info in 28..31) {
            refused { reader(info).unsigned(Long.MAX_VALUE) }
            refused { reader(0x40 or info, 0x41, 0xff).byteString() }
            refused { reader(0x80 or info, 0x01, 0xff).arrayHeader() }
        }
    }

    @Test
    fun unwrappingTakesExactlyOneByteString() {
        assertArrayEquals(bytes(0x11), Cbor.bytesOf(bytes(0x41, 0x11)))
        assertNull(Cbor.bytesOf(bytes(0x41, 0x11, 0x22, 0x33)))
        assertNull(Cbor.bytesOf(bytes(0x41, 0x11, 0x41, 0x22)))
        assertNull(Ur("psbt", bytes(0x63, 0x70, 0x73, 0x62)).bytes())
        refused { reader(0x41, 0x11, 0x22).run { byteString(); end() } }
    }

    @Test
    fun wellFormedItemsStillRead() {
        assertEquals(0xFFFF_FFFFL, reader(0x1a, 0xff, 0xff, 0xff, 0xff).unsigned(0xFFFF_FFFFL))
        assertEquals(Long.MAX_VALUE, reader(0x1b, 0x7f, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff).unsigned(Long.MAX_VALUE))
        assertEquals(5, reader(0x85, 1, 2, 3, 4, 5).arrayHeader())
        // A longer head than needed is still the same value
        assertEquals(3L, reader(0x19, 0x00, 0x03).unsigned(Long.MAX_VALUE))
        val r = reader(0x59, 0x00, 0x02, 0x11, 0x22, 0x99)
        assertArrayEquals(bytes(0x11, 0x22), r.byteString())
        refused { r.end() }
        // The writer's heads are the shortest
        for ((value, head) in listOf(0L to "00", 23L to "17", 24L to "1818", 255L to "18ff", 256L to "190100", 65_536L to "1a00010000", (1L shl 32) to "1b0000000100000000")) {
            assertEquals(head, TestUtils.bytesToHex(Cbor.head(Cbor.UNSIGNED, value)))
        }
    }
}
