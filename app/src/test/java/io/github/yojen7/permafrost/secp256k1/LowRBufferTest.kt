package io.github.yojen7.permafrost.secp256k1

import org.junit.Assert.*
import org.junit.Test

class LowRBufferTest {
    @Test fun retriesWipeThePreviousBufferAndKeepTheReturnedBuffer() {
        val high = List(2) { ByteArray(64) { -1 } }
        val low = ByteArray(64) { 1 }
        var call = 0
        var counter: ByteArray? = null
        val result = lowRSignature(null) { data ->
            when (call++) {
                0 -> { assertNull(data); high[0] }
                1 -> {
                    assertTrue(high[0].all { it == 0.toByte() })
                    counter = data
                    assertArrayEquals(ByteArray(32).apply { this[0] = 1 }, data)
                    high[1]
                }
                else -> {
                    assertTrue(high[1].all { it == 0.toByte() })
                    assertArrayEquals(ByteArray(32).apply { this[0] = 2 }, data)
                    low
                }
            }
        }
        assertSame(low, result)
        assertEquals(3, call)
        assertTrue(low.all { it == 1.toByte() })
        assertNotNull(counter)
        assertTrue(counter!!.all { it == 0.toByte() })
    }

    @Test fun retryCounterCarriesIntoTheNextByte() {
        var attempt = 0
        val accepted = ByteArray(64)
        val result = lowRSignature(null) { data ->
            if (attempt == 0) assertNull(data)
            if (attempt == 256) assertArrayEquals(ByteArray(32).apply { this[1] = 1 }, data)
            if (attempt++ == 256) accepted else ByteArray(64) { -1 }
        }
        assertSame(accepted, result)
        assertEquals(257, attempt)
    }

    @Test fun retryFailureWipesBothTheOldSignatureAndCounter() {
        val high = ByteArray(64) { -1 }
        var counter: ByteArray? = null
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            lowRSignature(null) { data ->
                if (calls++ == 0) high else {
                    counter = data
                    throw IllegalStateException("test signing failure")
                }
            }
        }
        assertTrue(high.all { it == 0.toByte() })
        assertNotNull(counter)
        assertTrue(counter!!.all { it == 0.toByte() })
    }

    @Test fun explicitNonceDataKeepsTheSingleAttemptAndCallerBuffer() {
        val ndata = ByteArray(32) { 7 }
        val high = ByteArray(64) { -1 }
        var calls = 0
        assertSame(high, lowRSignature(ndata) { data ->
            calls++
            assertSame(ndata, data)
            high
        })
        assertEquals(1, calls)
        assertTrue(ndata.all { it == 7.toByte() })
        assertTrue(high.all { it == (-1).toByte() })
    }
}
