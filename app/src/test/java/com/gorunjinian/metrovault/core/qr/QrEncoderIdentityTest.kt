package com.gorunjinian.metrovault.core.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import com.gorunjinian.bcur.UR
import com.gorunjinian.bcur.UREncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.Base64

/**
 * The QR codes Permafrost draws, for its real payloads, stay the same to the module and to the
 * drawn position while ZXing's encoder is trimmed and modernized; and the decoder reads them back
 * as it did.
 *
 * The payloads: the Sparrow export descriptor and the address QR of the BIP-84 test wallet (the
 * KAT kit's K1, mainnet and testnet), and the BC-UR `crypto-psbt` frames of KAT case kat-06's
 * signed PSBT at the three densities, plus a 3,000-byte PSBT for frames of the larger versions.
 * Each is encoded as QRCodeGenerator does (error correction M, UTF-8, a one-module margin, 768 by
 * 768). Each line of resources qr/encoder-golden.txt, recorded on ZXing 3.5.4 imported
 * unmodified, holds a payload's name, its size in modules, the SHA-256 of its modules and of its
 * 768 x 768 drawing, and whether the decoder reads it back from a clean picture (four positions
 * per module, quiet zone of four) and from the drawing itself: `reads`, `unread` or `misread`.
 * Every field must stay the same. ZXing 3.5.4 leaves three of these codes unread (see the golden
 * file); a later decoder should read them, and then the golden file says so.
 */
class QrEncoderIdentityTest {

    private companion object {
        const val SIZE = 768

        // The KAT kit (audit/kat/vectors/expected.json): wallet K1, the BIP-84 test mnemonic
        const val DESCRIPTOR_MAINNET = "wpkh([73c5da0a/84h/0h/0h]xpub6CatWdiZiodmUeTDp8LT5or8nmbKNcuyvz7WyksVFkKB4RHwCD3XyuvPEbvqAQY3rAPshWcMLoP2fMFMKHPJ4ZeZXYVUhLv1VMrjPC7PW6V/<0;1>/*)#qf45pmyh"
        const val DESCRIPTOR_TESTNET = "wpkh([73c5da0a/84h/1h/0h]tpubDC8msFGeGuwnKG9Upg7DM2b4DaRqg3CUZa5g8v2SRQ6K4NSkxUgd7HsL2XVWbVm39yBA4LAxysQAm397zwQSQoQgewGiYZqrA9DsP4zbQ1M/<0;1>/*)#lxek0ef2"
        const val ADDRESS_MAINNET = "bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
        const val ADDRESS_TESTNET = "bitcoin:tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl"

        // kat-06's signed PSBT, as the app signs it (byte-identical to the kit's, sign_check.py)
        const val KAT06_SIGNED = "cHNidP8BAHECAAAAAdsUDYv6+bs9WJ68wdTE3q/cicuMdAZyKGbHrbph1a51AQAAAAD9////AnARAQAAAAAAFgAURnX2hWtKMgNN9xKDUZGBiNnaWSWjdAAAAAAAABYAFC80qhzwClOwVaKRoDp9RfCmmItSBMIBAE8BBDWHzwMO9LGvgAAAADyMIDfuTBYh2g00jbURY3CaYi0NKDjd5thBnFH2MBxiA7iOD74/ZGM37ZO8DA87hD/PfSWJ5eyIR1TmQCAnqJC0EHPF2gpUAACAAQAAgAAAAIAAAQBxAgAAAAEpuARN7M26Lx4NpTYE+9yWmky1IaFXQOwU61zQMnu+TAAAAAAA/f///wIMNQAAAAAAABYAFOqz7V9QALB+DTVO1zx+LxAWW5oUoIYBAAAAAAAWABTQxKPvCemXtumeOX5Rj+PkGhGMobCtAQABAR+ghgEAAAAAABYAFNDEo+8J6Ze26Z45flGP4+QaEYyhIgIC56slN7XUnpcDCargbp5J82zhyf671E7I4NHMoLT5wxlIMEUCIQDln+H+aFJp8AAfFNDdd1DWUbFgZYSQosJAjUZJ40fyOgIgXAXqjN9bGZ6UGf8LlaTHt8ZcmvzyfSFVR6LvvoRP7z0BAQMEAQAAACIGAuerJTe11J6XAwmq4G6eSfNs4cn+u9ROyODRzKC0+cMZGHPF2gpUAACAAQAAgAAAAIAAAAAAAAAAAAAAIgIDXUnszVTQCZ5DZ2J3x6bUYl1hHaiKXfSb+VF6d5Gnd6UYc8XaClQAAIABAACAAAAAgAEAAAAAAAAAAA=="

        /** Large enough for several frames at every density. Seeded, so identical on every JVM. */
        val LARGE_PSBT = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()) +
            ByteArray(3000).also { java.util.Random(20261211L).nextBytes(it) }
    }

    /** The frames PSBTQREncoder shows for [psbt]: the first seqLen parts, upper case. */
    private fun urFrames(psbt: ByteArray, density: QRDensity): List<String> {
        val (max, min) = DensitySettings.getURFragmentLengths(density)
        val encoder = UREncoder(UR.fromBytes(psbt, "crypto-psbt"), max, min, 0)
        return List(encoder.seqLen) { encoder.nextPart().uppercase() }
    }

    private fun payloads(): List<Pair<String, String>> {
        val list = arrayListOf(
            "descriptor-mainnet" to DESCRIPTOR_MAINNET,
            "descriptor-testnet" to DESCRIPTOR_TESTNET,
            "address-mainnet" to ADDRESS_MAINNET,
            "address-testnet" to ADDRESS_TESTNET,
        )
        for ((name, psbt) in listOf("kat06" to Base64.getDecoder().decode(KAT06_SIGNED), "large" to LARGE_PSBT)) {
            for (density in QRDensity.entries) {
                urFrames(psbt, density).forEachIndexed { i, frame ->
                    list += "ur-$name-${density.name.lowercase()}-${i + 1}" to frame
                }
            }
        }
        return list
    }

    /** The modules, row by row, true for dark. */
    private fun modules(content: String): Array<BooleanArray> {
        val matrix = Encoder.encode(content, ErrorCorrectionLevel.M, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")).matrix
        return Array(matrix.height) { y -> BooleanArray(matrix.width) { x -> matrix.get(x, y).toInt() == 1 } }
    }

    /** What QRCodeGenerator draws, row by row, true for the foreground colour. */
    private fun drawing(content: String): BooleanArray {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, SIZE, SIZE, hints)
        return BooleanArray(SIZE * SIZE) { matrix[it % SIZE, it / SIZE] }
    }

    private fun decode(image: Luminance): String {
        val source = PlanarYUVLuminanceSource(image.bytes, image.width, image.height, 0, 0, image.width, image.height, false)
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    }

    private fun bits(rows: Array<BooleanArray>) =
        ByteArray(rows.size * rows.size) { if (rows[it / rows.size][it % rows.size]) 1 else 0 }

    private fun readBack(image: Luminance, content: String): String {
        val text = try {
            decode(image)
        } catch (_: Exception) {
            null
        }
        return when (text) {
            null -> "unread"
            content -> "reads"
            else -> "misread"
        }
    }

    @Test
    fun theAppsCodesAreUnchangedAndReadBackAsBefore() {
        val lines = payloads().map { (name, content) ->
            val modules = modules(content)
            val drawn = drawing(content)
            val drawnImage = Luminance(ByteArray(drawn.size) { if (drawn[it]) 0 else 0xFF.toByte() }, SIZE, SIZE)
            "$name ${modules.size} ${QrTestImages.sha256(bits(modules))} " +
                QrTestImages.sha256(ByteArray(drawn.size) { if (drawn[it]) 1 else 0 }) + " " +
                readBack(QrTestImages.picture(modules), content) + " " + readBack(drawnImage, content)
        }
        println(lines.joinToString("\n", "== QR encoder results\n", "\n== end"))
        val goldenFile = QrTestImages.resource("encoder-golden.txt")
        if (!Files.exists(goldenFile)) {
            println("no golden file yet: $goldenFile")
            return
        }
        val golden = Files.readAllLines(goldenFile).filter { it.isNotBlank() && !it.startsWith("#") }
        assertTrue("payloads: ${lines.size}", lines.size >= 20)
        assertTrue("codes read back", lines.count { it.endsWith(" reads reads") } >= lines.size - 3)
        assertEquals(golden.joinToString("\n"), lines.joinToString("\n"))
    }
}
