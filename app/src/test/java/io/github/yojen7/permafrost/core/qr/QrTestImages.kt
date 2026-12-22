package io.github.yojen7.permafrost.core.qr

import io.github.yojen7.permafrost.core.qr.zxing.decoder.QrDecoder
import io.github.yojen7.permafrost.core.qr.zxing.encoder.QrEncoder
import java.awt.geom.AffineTransform
import java.awt.image.AffineTransformOp
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlin.math.ceil

/** An image as the decoder reads it: one luminance byte per position, row by row. */
class Luminance(val bytes: ByteArray, val width: Int, val height: Int)

/** Test images and the helpers the QR tests share. JVM only (java.awt). */
object QrTestImages {

    /** ZXing 3.5.4's QR black-box sets, as ZXing's QRCodeBlackBoxNTestCase read them. */
    val SETS = (1..6).map { "qrcode-$it" }
    val ROTATIONS = listOf(0f, 90f, 180f, 270f)

    fun setDir(set: String): Path = Paths.get("src/test/resources/blackbox/$set")

    /** The images of [set] and the text each holds, in file name order. */
    fun images(set: String): List<Pair<Path, String>> {
        val dir = setDir(set)
        check(Files.isDirectory(dir)) { "no $dir (run from app/)" }
        return Files.list(dir).use { paths ->
            paths.filter { it.fileName.toString().endsWith(".png") }.toList()
        }.sortedBy { it.fileName.toString().substringBefore('.').toInt() }
            .map { it to String(Files.readAllBytes(dir.resolve(baseName(it) + ".txt")), Charsets.UTF_8) }
    }

    fun baseName(path: Path) = path.fileName.toString().substringBefore('.')

    fun read(path: Path): BufferedImage = ImageIO.read(path.toFile())

    /**
     * The luminance of [image] as ZXing's BufferedImageLuminanceSource computes it: a grey image's
     * own bytes, otherwise (306 R + 601 G + 117 B + 512) >> 10 per position, and white where the
     * alpha is 0.
     */
    fun luminance(image: BufferedImage): Luminance {
        val w = image.width
        val h = image.height
        val out = ByteArray(w * h)
        if (image.type == BufferedImage.TYPE_BYTE_GRAY) {
            image.raster.getDataElements(0, 0, w, h, out)
            return Luminance(out, w, h)
        }
        val row = IntArray(w)
        for (y in 0 until h) {
            image.getRGB(0, y, w, 1, row, 0, w)
            for (x in 0 until w) {
                val argb = row[x]
                out[y * w + x] = if (argb ushr 24 == 0) {
                    0xFF.toByte()
                } else {
                    ((306 * ((argb shr 16) and 0xFF) + 601 * ((argb shr 8) and 0xFF) + 117 * (argb and 0xFF) + 0x200) shr 10).toByte()
                }
            }
        }
        return Luminance(out, w, h)
    }

    /** [image] turned clockwise by [degrees], as ZXing's AbstractBlackBoxTestCase.rotateImage did. */
    fun rotate(image: BufferedImage, degrees: Float): BufferedImage {
        if (degrees == 0f) return image
        var original = image
        if (original.type == BufferedImage.TYPE_BYTE_INDEXED || original.type == BufferedImage.TYPE_BYTE_BINARY) {
            val argb = BufferedImage(original.width, original.height, BufferedImage.TYPE_INT_ARGB)
            val g = argb.createGraphics()
            g.drawImage(original, 0, 0, null)
            g.dispose()
            original = argb
        }
        val radians = Math.toRadians(degrees.toDouble())
        var at = AffineTransform()
        at.rotate(radians, original.width / 2.0, original.height / 2.0)
        val bounds = AffineTransformOp(at, AffineTransformOp.TYPE_BICUBIC).getBounds2D(original)
        val width = ceil(bounds.width).toInt()
        val height = ceil(bounds.height).toInt()
        at = AffineTransform()
        at.rotate(radians, width / 2.0, height / 2.0)
        at.translate((width - original.width) / 2.0, (height - original.height) / 2.0)
        return AffineTransformOp(at, AffineTransformOp.TYPE_BICUBIC)
            .filter(original, BufferedImage(width, height, original.type))
    }

    /**
     * A clean picture of a QR code's [modules] (true is dark), as a phone would show it:
     * [scale] positions per module and a quiet zone of four modules.
     */
    fun picture(modules: Array<BooleanArray>, scale: Int = 4): Luminance {
        val n = modules.size
        val side = (n + 8) * scale
        val out = ByteArray(side * side) { 0xFF.toByte() }
        for (y in 0 until n) for (x in 0 until n) {
            if (!modules[y][x]) continue
            for (dy in 0 until scale) for (dx in 0 until scale) {
                out[((y + 4) * scale + dy) * side + (x + 4) * scale + dx] = 0
            }
        }
        return Luminance(out, side, side)
    }

    /**
     * What QRCodeGenerator.generateQRCode draws, [size] by [size] row by row, true for the
     * foreground: the code at error correction M with a one-module margin, scaled by the largest
     * whole number that fits and centred, as ZXing's QRCodeWriter drew it.
     */
    fun draw(content: String, size: Int): BooleanArray {
        val modules = QrEncoder.encode(content)
        val scale = QRCodeGenerator.Scale(modules.size, size)
        val output = BooleanArray(size * size)
        val row = BooleanArray(size)
        for (y in 0 until size) {
            QRCodeGenerator.fillRow(modules, scale, size, y, row)
            row.copyInto(output, y * size)
        }
        return output
    }

    /**
     * The measures of [content] as a QR code: its side in modules, SHA-256 of its modules (a byte
     * each, 1 for dark, row by row), SHA-256 of the app's 768 x 768 drawing of it (a byte per pixel,
     * 1 for dark), then what the scanner makes of a clean picture of its modules and of the drawing:
     * reads, misread or unread.
     */
    fun measure(content: String): List<String> {
        val modules = QrEncoder.encode(content)
        val n = modules.size
        val drawn = draw(content, 768)
        fun readBack(image: Luminance): String =
            when (runCatching { QrDecoder.decode(image.bytes, image.width, image.height) }.getOrNull()) {
                null -> "unread"
                content -> "reads"
                else -> "misread"
            }
        return listOf(
            "$n",
            sha256(ByteArray(n * n) { if (modules[it / n][it % n]) 1 else 0 }),
            sha256(ByteArray(drawn.size) { if (drawn[it]) 1 else 0 }),
            readBack(picture(modules)),
            readBack(Luminance(ByteArray(drawn.size) { if (drawn[it]) 0 else 0xFF.toByte() }, 768, 768)),
        )
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun resource(name: String): Path = Paths.get("src/test/resources/qr/$name")
}
