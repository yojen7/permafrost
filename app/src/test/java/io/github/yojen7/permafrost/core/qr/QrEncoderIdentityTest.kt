package io.github.yojen7.permafrost.core.qr

import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.core.qr.zxing.decoder.QrDecoder
import io.github.yojen7.permafrost.core.qr.zxing.encoder.QrEncoder
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

/**
 * The QR codes Permafrost draws for its real payloads stay the same to the module and to the
 * drawn position, and the decoder reads them back as it did.
 *
 * The payloads: the export descriptor of the KAT kit's K1 (mainnet and testnet), a 3,000-byte PSBT
 * as `crypto-psbt` frames at the three densities, for the larger versions, and one frame above
 * version 18, each encoded and drawn (QRCodeGenerator.fillRow) as the app does. (The KAT kit's signed
 * PSBTs and addresses are in qr-corpus.tsv.) Each line of resources qr/encoder-golden.txt, whose
 * header says where each comes from, holds a payload's name and its [QrTestImages.measure].
 */
class QrEncoderIdentityTest {

    internal companion object {
        // The KAT kit (KatKit): wallet K1, the BIP-84 test mnemonic
        const val DESCRIPTOR_MAINNET = "wpkh([73c5da0a/84h/0h/0h]xpub6CatWdiZiodmUeTDp8LT5or8nmbKNcuyvz7WyksVFkKB4RHwCD3XyuvPEbvqAQY3rAPshWcMLoP2fMFMKHPJ4ZeZXYVUhLv1VMrjPC7PW6V/<0;1>/*)#qf45pmyh"
        const val DESCRIPTOR_TESTNET = "wpkh([73c5da0a/84h/1h/0h]tpubDC8msFGeGuwnKG9Upg7DM2b4DaRqg3CUZa5g8v2SRQ6K4NSkxUgd7HsL2XVWbVm39yBA4LAxysQAm397zwQSQoQgewGiYZqrA9DsP4zbQ1M/<0;1>/*)#lxek0ef2"

        // kat-06's signed PSBT as the app signs it now: the KAT kit's bytes, low-R
        val KAT06_SIGNED: String get() = KatKit.case("kat-06").signedPsbt!!

        /** Large enough for several frames at every density. Seeded, so identical on every JVM. */
        val LARGE_PSBT = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()) +
            ByteArray(3000).also { java.util.Random(20261211L).nextBytes(it) }
    }

    private fun payloads(): List<Pair<String, String>> {
        val list = arrayListOf("descriptor-mainnet" to DESCRIPTOR_MAINNET, "descriptor-testnet" to DESCRIPTOR_TESTNET)
        for (density in QRDensity.entries) {
            PSBTQREncoder.urFrames(LARGE_PSBT, density).forEachIndexed { i, frame ->
                list += "ur-large-${density.name.lowercase()}-${i + 1}" to frame
            }
        }
        // Above version 18: 1,597 bytes are a 1,600-byte message, four fragments of the full 400
        // bytes at high density, 855 characters a frame, version 19
        list += "ur-v19-high-1" to PSBTQREncoder.urFrames(LARGE_PSBT.copyOf(1597), QRDensity.HIGH).first()
        return list
    }

    @Test
    fun theAppsCodesAreUnchangedAndReadBackAsBefore() {
        val golden = Files.readAllLines(QrTestImages.resource("encoder-golden.txt")).filter { it.isNotBlank() && !it.startsWith("#") }
        val lines = payloads().map { (name, content) -> "$name ${QrTestImages.measure(content).joinToString(" ")}" }
        assertEquals(golden.joinToString("\n"), lines.joinToString("\n"))
    }

    @Test
    fun aLightCodeOnADarkGroundReads() {
        val picture = QrTestImages.picture(QrEncoder.encode(DESCRIPTOR_MAINNET))
        val inverted = ByteArray(picture.bytes.size) { picture.bytes[it].toInt().inv().toByte() }
        assertEquals(DESCRIPTOR_MAINNET, QrDecoder.decode(inverted, picture.width, picture.height))
    }
}
