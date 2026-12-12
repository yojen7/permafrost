package com.gorunjinian.metrovault.core.qr

import com.google.zxing.BinaryBitmap
import com.google.zxing.BufferedImageLuminanceSource
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * ZXing's QR black-box images (resources blackbox/qrcode-1 to -6, from ZXing 3.5.4) through the
 * absorbed decoder, image by image: the measure that decoding does not get worse while ZXing's
 * code is trimmed and modernized.
 *
 * For each set and rotation (0, 90, 180 and 270 degrees, as ZXing's QRCodeBlackBoxNTestCase) it
 * finds which images decode to the text they hold, in three ways:
 *  - plain: no hints, as the scanner decodes a frame;
 *  - tryHarder: with ZXing's TRY_HARDER hint (MetroVault's scanner used it on every frame);
 *  - scanner: plain, then the same binarized image inverted, as QrScannerView tries a frame.
 * The images that decode are checked against resources qr/blackbox-baseline.txt, measured on
 * ZXing 3.5.4 imported unmodified: every image there must still decode, and none may misread
 * (ZXing 3.5.4 misreads none). ZXing's own
 * QRCodeBlackBoxNTestCase run the same images against ZXing's required counts.
 */
class QrDecoderBlackBoxTest {

    private enum class Way { PLAIN, TRY_HARDER, SCANNER }

    private fun decode(image: Luminance, way: Way): String? {
        val source = PlanarYUVLuminanceSource(image.bytes, image.width, image.height, 0, 0, image.width, image.height, false)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val reader = QRCodeReader()
        val hints = if (way == Way.TRY_HARDER) mapOf(DecodeHintType.TRY_HARDER to true) else null
        return try {
            reader.decode(bitmap, hints).text
        } catch (_: Exception) {
            if (way != Way.SCANNER) return null
            try {
                bitmap.blackMatrix.flip()
                reader.decode(bitmap).text
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * One line per set, rotation and way, `qrcode-1 0 plain 17/20: 1 2 3 ...` (the images that
     * decode), and one for the misreads, `qrcode-1 0 plain-misread 1: 7`.
     */
    private fun measure(): List<String> {
        val lines = ArrayList<String>()
        for (set in QrTestImages.SETS) {
            val images = QrTestImages.images(set)
            for (rotation in QrTestImages.ROTATIONS) {
                val passed = Way.entries.associateWith { ArrayList<String>() }
                val misread = Way.entries.associateWith { ArrayList<String>() }
                for ((path, expected) in images) {
                    val rotated = QrTestImages.rotate(QrTestImages.read(path), rotation)
                    val luminance = QrTestImages.luminance(rotated)
                    checkLuminance(rotated, luminance)
                    for (way in Way.entries) {
                        val text = decode(luminance, way) ?: continue
                        (if (text == expected) passed else misread).getValue(way).add(QrTestImages.baseName(path))
                    }
                }
                for (way in Way.entries) {
                    val name = way.name.lowercase().replace("_h", "H")
                    val ok = passed.getValue(way)
                    lines += "$set ${rotation.toInt()} $name ${ok.size}/${images.size}: ${ok.joinToString(" ")}"
                    val bad = misread.getValue(way)
                    if (bad.isNotEmpty()) lines += "$set ${rotation.toInt()} $name-misread ${bad.size}: ${bad.joinToString(" ")}"
                }
            }
        }
        return lines
    }

    /** The test's luminance is ZXing's BufferedImageLuminanceSource's, byte for byte. */
    private fun checkLuminance(image: java.awt.image.BufferedImage, luminance: Luminance) {
        assertArrayEquals(BufferedImageLuminanceSource(image).matrix, luminance.bytes)
    }

    @Test
    fun everyImageThatDecodedStillDecodes() {
        val lines = measure()
        println(lines.joinToString("\n", "== QR black-box results\n", "\n== end"))
        val baselineFile = QrTestImages.resource("blackbox-baseline.txt")
        if (!Files.exists(baselineFile)) {
            println("no baseline yet: $baselineFile")
            return
        }
        fun key(line: String) = line.split(' ').take(3).joinToString(" ")
        fun images(line: String) = line.substringAfter(": ").split(' ').filter { it.isNotEmpty() }.toSet()
        val now = lines.associate { key(it) to images(it) }
        val lost = ArrayList<String>()
        val gained = ArrayList<String>()
        for (line in Files.readAllLines(baselineFile).filter { it.isNotBlank() && !it.startsWith("#") }) {
            val key = key(line)
            if (key.endsWith("-misread")) continue
            val before = images(line)
            val after = now[key].orEmpty()
            (before - after).takeIf { it.isNotEmpty() }?.let { lost += "$key: $it" }
            (after - before).takeIf { it.isNotEmpty() }?.let { gained += "$key: $it" }
        }
        println("gained over the baseline: $gained")
        assertTrue("images that no longer decode: $lost", lost.isEmpty())
        assertTrue("images misread: ${lines.filter { "-misread " in it }}", lines.none { "-misread " in it })
    }
}
