package io.github.yojen7.permafrost.core.qr.zxing.decoder

import io.github.yojen7.permafrost.core.qr.Luminance
import io.github.yojen7.permafrost.core.qr.QrTestImages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * ZXing's QR black-box images (resources blackbox/qrcode-1 to -6, from ZXing 3.5.4) through the
 * absorbed decoder, image by image: the measure that decoding does not get worse while ZXing's
 * code is trimmed and modernized.
 *
 * For each set and rotation (0, 90, 180 and 270 degrees, as ZXing's QRCodeBlackBoxNTestCase) it
 * finds which images decode to the text they hold, in two ways:
 *  - plain: dark on light only, as ZXing's QRCodeReader read an image;
 *  - scanner: plain, then the same binarized image inverted, then turned a quarter, as
 *    QrScannerView tries a frame.
 * The images that decode are checked against resources qr/blackbox-baseline.txt, measured on
 * ZXing 3.5.4 imported unmodified: every image there whose text is ASCII must still decode, and
 * none may misread (ZXing 3.5.4 misreads none). Permafrost reads ASCII payloads only, so the
 * decoder no longer reads Kanji or guesses Shift_JIS, and the 14 images of Japanese text in
 * qrcode-2 are out of scope. The baseline's third way, tryHarder (ZXing's TRY_HARDER hint, which
 * MetroVault's scanner used on every frame), went with the hint; it decoded the same images as
 * plain. ZXing's own QRCodeBlackBoxNTestCase asked only for a count of these images per set and
 * rotation, each count the size of the baseline's plain list, so this test stands for them.
 */
/**
 * Dark on light only, as ZXing's QRCodeReader read an image: QrDecoder.decode without its retries.
 * Here, in the decoder's package, since only tests read an image this way.
 */
internal fun decodePlain(luminance: ByteArray, width: Int, height: Int): String? = try {
    Decoder.decode(Detector(HybridBinarizer.binarize(luminance, width, height)).detect())
} catch (_: ReaderException) {
    null
}

class QrDecoderBlackBoxTest {

    private enum class Way { PLAIN, SCANNER }

    private fun decode(image: Luminance, way: Way): String? = when (way) {
        Way.PLAIN -> decodePlain(image.bytes, image.width, image.height)
        Way.SCANNER -> QrDecoder.decode(image.bytes, image.width, image.height)
    }

    /** The images of [set] whose text is ASCII, the ones in scope. */
    private fun asciiImages(set: String) = QrTestImages.images(set).filter { (_, text) -> text.all { it.code <= 0x7F } }

    /**
     * One line per set, rotation and way, `qrcode-1 0 plain 17/20: 1 2 3 ...` (the images in
     * scope that decode), and one for the misreads, `qrcode-1 0 plain-misread 1: 7`.
     */
    private fun measure(): List<String> {
        val lines = ArrayList<String>()
        for (set in QrTestImages.SETS) {
            val images = asciiImages(set)
            for (rotation in QrTestImages.ROTATIONS) {
                val passed = Way.entries.associateWith { ArrayList<String>() }
                val misread = Way.entries.associateWith { ArrayList<String>() }
                for ((path, expected) in images) {
                    val rotated = QrTestImages.rotate(QrTestImages.read(path), rotation)
                    val luminance = QrTestImages.luminance(rotated)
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

    @Test
    fun everyImageThatDecodedStillDecodes() {
        val lines = measure()
        println(lines.joinToString("\n", "== QR black-box results\n", "\n== end"))
        val baselineFile = QrTestImages.resource("blackbox-baseline.txt")
        assertTrue("missing QR black-box baseline: $baselineFile", Files.isRegularFile(baselineFile))
        fun key(line: String) = line.split(' ').take(3).joinToString(" ")
        fun images(line: String) = line.substringAfter(": ").split(' ').filter { it.isNotEmpty() }.toSet()
        val now = lines.associate { key(it) to images(it) }
        val outOfScope = QrTestImages.SETS.associateWith { set ->
            QrTestImages.images(set).map { (path, _) -> QrTestImages.baseName(path) }.toSet() -
                asciiImages(set).map { (path, _) -> QrTestImages.baseName(path) }.toSet()
        }
        println("out of scope (not ASCII): $outOfScope")
        val lost = ArrayList<String>()
        val gained = ArrayList<String>()
        val checkedKeys = HashSet<String>()
        for (line in Files.readAllLines(baselineFile).filter { it.isNotBlank() && !it.startsWith("#") }) {
            val key = key(line)
            if (key.endsWith("-misread") || key.endsWith(" tryHarder")) continue
            assertTrue("missing black-box measurement for baseline key: $key", key in now)
            checkedKeys += key
            val before = images(line) - outOfScope.getValue(key.substringBefore(' '))
            val after = now.getValue(key)
            (before - after).takeIf { it.isNotEmpty() }?.let { lost += "$key: $it" }
            (after - before).takeIf { it.isNotEmpty() }?.let { gained += "$key: $it" }
        }
        assertEquals("black-box baseline must cover every measured set, rotation and way", now.keys, checkedKeys)
        println("gained over the baseline: $gained")
        assertTrue("images that no longer decode: $lost", lost.isEmpty())
        assertTrue("images misread: ${lines.filter { "-misread " in it }}", lines.none { "-misread " in it })
    }
}
