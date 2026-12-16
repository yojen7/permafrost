package io.github.yojen7.permafrost.core.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.Base64

/**
 * The BC-UR frames Permafrost shows for a signed PSBT stay the same, character for character, while
 * the UR code is absorbed, trimmed and modernized: [PSBTQREncoder.urFrames] for KAT case kat-06's
 * signed PSBT and for the 3,000-byte PSBT of [QrEncoderIdentityTest], at the three densities, and
 * for a 45-byte PSBT that fits one frame at each. Resources qr/ur-golden.txt, recorded with the
 * published bcur-kotlin 1.1.0, holds one line per frame: its name and its text.
 */
class UrEncoderIdentityTest {

    /** Starts like a PSBT and fits one fragment at every density. */
    private val small = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()) + ByteArray(40) { it.toByte() }

    private fun frames(): List<String> =
        listOf(
            "kat06" to Base64.getDecoder().decode(QrEncoderIdentityTest.KAT06_SIGNED),
            "large" to QrEncoderIdentityTest.LARGE_PSBT,
            "small" to small,
        ).flatMap { (name, psbt) ->
            QRDensity.entries.flatMap { density ->
                PSBTQREncoder.urFrames(psbt, density).mapIndexed { i, frame ->
                    "ur-$name-${density.name.lowercase()}-${i + 1} $frame"
                }
            }
        }

    @Test
    fun theAppsUrFramesAreUnchanged() {
        val lines = frames()
        println(lines.joinToString("\n", "== UR frames\n", "\n== end"))
        val goldenFile = QrTestImages.resource("ur-golden.txt")
        assertTrue("missing UR encoder golden file: $goldenFile", Files.isRegularFile(goldenFile))
        val golden = Files.readAllLines(goldenFile).filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(golden.joinToString("\n"), lines.joinToString("\n"))
    }
}
