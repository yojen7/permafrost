package io.github.yojen7.permafrost.core.qr.ur

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Paths
import java.util.Random

/**
 * Permafrost's: the UR decoder reads a frame or refuses it, and never throws, whatever the text;
 * only a frame it takes fixes the scan's type (FINDINGS.md U08-8, bcur's half; the audit's
 * U08BcurLibraryTest.u08_8_receivePart_* and u08_8_aRejectedFirstFrame_*).
 */
class URDecoderInputTest {

    /** Real frames: KAT kat-06 from the KAT kit's encoder, 2 and 7 parts, and as one UR. */
    private val frames: List<String> = Files.readAllLines(Paths.get("src/test/resources/qr/kat06-ur-frames.txt"))
        .filter { it.startsWith("frame ") || it.startsWith("low ") || it.startsWith("single ") }
        .map { it.substringAfter(' ') }

    @Test
    fun theAuditsMalformedFramesAreRefused() {
        val shortFountain = Bytewords.encode(byteArrayOf(0x85.toByte(), 0x01))
        for (frame in listOf("ur:bytes/1-2/zzzz", "ur:bytes/aaaaaaaa", "ur:bytes/1-2/$shortFountain", "ur:", "ur:/", "", "ur:bytes/1-2/", "ur:bytes/99999999999999999999-2/aaaa")) {
            assertEquals(frame, UrDecoder.Result.Ignored, UrDecoder().receive(frame))
        }
    }

    /** 20,000 frames changed at random: a letter swapped (for any character, ASCII or not), dropped, added, or the frame cut. */
    @Test
    fun noFrameThrows() {
        val random = Random(8)
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789:/- Kİÿ\u0000"
        repeat(20_000) {
            val frame = StringBuilder(frames[random.nextInt(frames.size)])
            repeat(1 + random.nextInt(3)) {
                if (frame.isEmpty()) return@repeat
                val i = random.nextInt(frame.length)
                when (random.nextInt(4)) {
                    0 -> frame.setCharAt(i, alphabet[random.nextInt(alphabet.length)])
                    1 -> frame.deleteCharAt(i)
                    2 -> frame.insert(i, alphabet[random.nextInt(alphabet.length)])
                    else -> frame.setLength(i)
                }
            }
            // Alone, and in the middle of a scan
            UrDecoder().receive(frame.toString())
            UrDecoder().apply { receive(frames[2]) }.receive(frame.toString())
        }
    }

    @Test
    fun aRefusedFirstFrameDoesNotFixTheType() {
        val good = UrEncoder.encode("bytes", byteArrayOf(1, 2, 3), 1000, 10).single()
        val decoder = UrDecoder()
        assertEquals(UrDecoder.Result.Ignored, decoder.receive("ur:psbt/1-2/zzzz"))
        val result = decoder.receive(good)
        assertEquals("bytes", (result as UrDecoder.Result.Complete).ur.type)
    }

    /** U+212A, the Kelvin sign, lower-cases to k: bcur-kotlin read a frame holding it as one with k. */
    @Test
    fun aUrIsAsciiOnly() {
        val frame = frames.first { it.startsWith("UR:CRYPTO-PSBT/1-") && 'K' in it.substringAfterLast('/') }
        assertTrue(UrDecoder().receive(frame) == UrDecoder.Result.Taken)
        val i = frame.lastIndexOf('/') + 1 + frame.substringAfterLast('/').indexOf('K')
        assertEquals(UrDecoder.Result.Ignored, UrDecoder().receive(frame.replaceRange(i, i + 1, "K")))
    }
}
