package io.github.yojen7.permafrost.core.qr.ur

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.CRC32

/** The join of a fountain message: the padding must be zero and the CRC the declared one (R-025). */
class FountainJoinTest {

    private fun crc(message: ByteArray) = CRC32().apply { update(message) }.value

    /** Feeds the pure parts 1..seqLen of [message], with [tamper] applied to the last fragment. */
    private fun decode(message: ByteArray, fragmentLen: Int, tamper: (ByteArray) -> Unit = {}): FountainDecoder {
        val fragments = Fountain.fragments(message, fragmentLen)
        tamper(fragments.last())
        val decoder = FountainDecoder()
        fragments.forEachIndexed { i, data ->
            assertTrue(decoder.receive(FountainPart((i + 1).toLong(), fragments.size, message.size, crc(message), data)))
        }
        return decoder
    }

    @Test
    fun aMessageWithPaddingJoinsToItsExactLength() {
        val message = ByteArray(25) { (it + 1).toByte() }
        val result = decode(message, 10).result as FountainDecoder.Result.Complete
        assertArrayEquals(message, result.message)
    }

    @Test
    fun aMessageThatFillsItsFragmentsJoinsWithoutPadding() {
        val message = ByteArray(30) { (it * 3).toByte() }
        val result = decode(message, 10).result as FountainDecoder.Result.Complete
        assertArrayEquals(message, result.message)
    }

    @Test
    fun nonZeroPaddingFailsTheJoin() {
        val message = ByteArray(25) { (it + 1).toByte() }
        val decoder = decode(message, 10) { last -> last[last.size - 1] = 1 }
        assertEquals(FountainDecoder.Result.Failed(UrDecoder.Failure.CHECKSUM), decoder.result)
    }

    @Test
    fun aWrongChecksumFailsTheJoin() {
        val message = ByteArray(25) { (it + 1).toByte() }
        val decoder = decode(message, 10) { last -> last[0] = (last[0] + 1).toByte() }
        assertEquals(FountainDecoder.Result.Failed(UrDecoder.Failure.CHECKSUM), decoder.result)
    }

    @Test
    fun fragmentLengthRefusesAZeroMinimumInsteadOfDividingByZero() {
        for ((min, max) in listOf(0 to 100, 10 to 0, -1 to 100)) {
            try {
                Fountain.fragmentLength(100, min, max)
                org.junit.Assert.fail("expected IllegalArgumentException for $min, $max")
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
