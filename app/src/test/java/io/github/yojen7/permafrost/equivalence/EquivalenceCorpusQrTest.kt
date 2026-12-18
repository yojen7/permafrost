package io.github.yojen7.permafrost.equivalence

import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.core.qr.Luminance
import io.github.yojen7.permafrost.core.qr.PSBTQREncoder
import io.github.yojen7.permafrost.core.qr.QRDensity
import io.github.yojen7.permafrost.core.qr.QRCodeGenerator
import io.github.yojen7.permafrost.core.qr.QrTestImages
import io.github.yojen7.permafrost.core.qr.ur.FragmentChooser
import io.github.yojen7.permafrost.core.qr.ur.UrDecoder
import io.github.yojen7.permafrost.core.qr.zxing.common.ErrorCorrectionLevel
import io.github.yojen7.permafrost.core.qr.zxing.decoder.QrDecoder
import io.github.yojen7.permafrost.core.qr.zxing.encoder.QrEncoder
import io.github.yojen7.permafrost.domain.service.bitcoin.AccountExport
import io.github.yojen7.permafrost.domain.service.bitcoin.ExportFormat
import io.github.yojen7.permafrost.domain.service.scan.InvalidKind
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.domain.service.scan.ScanSession
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.assertMatchesGolden
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.b64Decode
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.b64Encode
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.escape
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.hex
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.katMaster
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.sha256Hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Stage 0 (R-001) QR equivalence corpus: exact UR strings for current low-R KAT signed PSBTs and
 * account exports, QR module matrices, 768x768 rendered drawings, round-trip fountain assembly,
 * FragmentChooser index sequences (R-025), scan invalidation (R-023), and ZXing black-box decoded
 * image identities across all 6 image sets.
 */
class EquivalenceCorpusQrTest {

    private companion object {
        const val RENDER_SIZE = 768
    }

    private fun moduleBits(rows: Array<BooleanArray>): ByteArray =
        ByteArray(rows.size * rows.size) { if (rows[it / rows.size][it % rows.size]) 1 else 0 }

    private fun drawnBits(drawn: BooleanArray): ByteArray =
        ByteArray(drawn.size) { if (drawn[it]) 1 else 0 }

    private fun decodeStatus(image: Luminance, expected: String): String {
        val text = runCatching { QrDecoder.decode(image.bytes, image.width, image.height) }.getOrNull()
        return when (text) {
            null -> "unread"
            expected -> "reads"
            else -> "misread"
        }
    }

    private fun encodeAndMeasure(content: String): String {
        val modules = QrEncoder.encode(content, ErrorCorrectionLevel.M)
        val drawn = QRCodeGenerator.draw(content, RENDER_SIZE)
        val drawnImage = Luminance(ByteArray(drawn.size) { if (drawn[it]) 0 else 0xFF.toByte() }, RENDER_SIZE, RENDER_SIZE)
        val cleanStatus = decodeStatus(QrTestImages.picture(modules), content)
        val drawnStatus = decodeStatus(drawnImage, content)
        return listOf(
            modules.size.toString(),
            sha256Hex(moduleBits(modules)),
            sha256Hex(drawnBits(drawn)),
            cleanStatus,
            drawnStatus,
        ).joinToString("\t")
    }

    internal fun computeRows(): List<String> {
        val rows = ArrayList<String>()

        // 1. Existing QR golden resources must exist and be non-empty (fail explicitly if removed)
        for (resName in listOf("blackbox-baseline.txt", "encoder-golden.txt", "ur-golden.txt", "kat06-ur-frames.txt")) {
            val path = QrTestImages.resource(resName)
            assertTrue("missing existing QR golden resource: $path", Files.isRegularFile(path))
            val raw = Files.readAllBytes(path)
            assertTrue("empty existing QR golden resource: $path", raw.isNotEmpty())
            rows += listOf("QR_RESOURCE", resName, "present=true").joinToString("\t")
        }

        // 2. Current low-R KAT signed PSBTs -> UR frames, QR modules, 768x768 drawing, round-trip scan
        for (caseId in listOf("kat-01", "kat-02", "kat-06", "kat-07")) {
            val signedB64 = checkNotNull(KatKit.case(caseId).signedPsbt) { caseId }
            val signedBytes = b64Decode(signedB64)
            for (density in QRDensity.entries) {
                val frames = PSBTQREncoder.urFrames(signedBytes, density)
                val session = ScanSession()
                var completed: ScannedPayload? = null
                frames.forEachIndexed { idx, frame ->
                    rows += listOf(
                        "QR_PSBT_FRAME",
                        "$caseId-${density.name.lowercase()}-${idx + 1}/${frames.size}",
                        encodeAndMeasure(frame),
                        frame,
                    ).joinToString("\t")
                    val upd = session.receive(frame)
                    if (upd is ScanSession.Update.Complete) completed = upd.payload
                }
                assertTrue("$caseId ${density.name} must reassemble", completed is ScannedPayload.Psbt)
                assertEquals("$caseId ${density.name} round-trip", signedB64, b64Encode((completed as ScannedPayload.Psbt).bytes))
            }
        }

        // 3. Account export (default crypto-output) CBOR, UR, QR modules & 768x768 drawing
        val exportCases = listOf(
            Triple("K1", "m/84'/0'/0'", false),
            Triple("K1", "m/84'/1'/0'", true),
            Triple("K1", "m/84'/0'/1'", false),
            Triple("K1", "m/84'/0'/99'", false),
            Triple("K2", "m/84'/0'/0'", false),
            Triple("K2", "m/84'/1'/0'", true),
            Triple("K3", "m/84'/0'/0'", false),
            Triple("K3", "m/84'/1'/0'", true),
        )
        for ((walletId, path, isTestnet) in exportCases) {
            val wallet = KatKit.wallet(walletId)
            val master = katMaster(wallet)
            try {
                val acc = master.derivePrivateKey(KeyPath(path)).extendedPublicKey
                val fp = wallet.fingerprint.toLong(16)
                val cbor = AccountExport.cbor(ExportFormat.CRYPTO_OUTPUT, fp, acc, isTestnet)
                val ur = AccountExport.ur(ExportFormat.CRYPTO_OUTPUT, fp, acc, isTestnet)
                val upper = ur.uppercase()
                val decoded = (UrDecoder().receive(upper) as UrDecoder.Result.Complete).ur
                assertEquals("crypto-output", decoded.type)
                assertArrayEquals("$walletId $path cbor round-trip", cbor, decoded.cbor)
                rows += listOf(
                    "QR_EXPORT",
                    "$walletId:$path",
                    hex(cbor),
                    ur,
                    encodeAndMeasure(upper),
                ).joinToString("\t")
            } finally {
                master.wipe()
            }
        }

        // 4. Address QR codes (bitcoin:<addr>)
        for (wallet in KatKit.wallets) {
            for ((netName, net) in listOf("mainnet" to wallet.mainnet, "testnet" to wallet.testnet)) {
                val content = "bitcoin:${net.addresses.getValue("receive0").address}"
                rows += listOf("QR_ADDRESS", "${wallet.id}:$netName", content, encodeAndMeasure(content)).joinToString("\t")
            }
        }

        // 5. Fountain FragmentChooser exact fragment index sequences (locks R-025 Fenwick rewrite)
        val seqLens = listOf(2, 3, 5, 7, 13, 31, 64, 128)
        val checksums = listOf(0L, 0x1234_5678L, 0xDEAD_BEEFL, 0xFFFF_FFFFL)
        for (seqLen in seqLens) {
            val chooser = FragmentChooser(seqLen)
            for (checksum in checksums) {
                val seqNums = (1L..(seqLen + 25L)).toList() + listOf(1000L, 10000L)
                val serialized = seqNums.joinToString("|") { seqNum ->
                    "$seqNum:" + chooser.choose(seqNum, checksum).joinToString(",")
                }
                val sampleFirstMixed = chooser.choose(seqLen.toLong() + 1L, checksum).joinToString(",")
                val sampleDeep = chooser.choose(1000L, checksum).joinToString(",")
                rows += listOf(
                    "FOUNTAIN_CHOOSE",
                    "len=$seqLen:crc=${"%08x".format(checksum)}",
                    sha256Hex(serialized.toByteArray(Charsets.UTF_8)),
                    "m1=$sampleFirstMixed",
                    "s1000=$sampleDeep",
                ).joinToString("\t")
            }
        }

        // 6. Black-box decoded image identities across all 6 ZXing sets (plain and scanner)
        for (set in QrTestImages.SETS) {
            val asciiImages = QrTestImages.images(set).filter { (_, text) -> text.all { it.code <= 0x7F } }
            for (rotation in QrTestImages.ROTATIONS) {
                val plainOk = ArrayList<String>()
                val scannerOk = ArrayList<String>()
                val misreads = ArrayList<String>()
                for ((path, expected) in asciiImages) {
                    val name = QrTestImages.baseName(path)
                    val lum = QrTestImages.luminance(QrTestImages.rotate(QrTestImages.read(path), rotation))
                    val p = QrDecoder.decodePlain(lum.bytes, lum.width, lum.height)
                    if (p == expected) plainOk += name else if (p != null) misreads += "plain:$name"
                    val s = QrDecoder.decode(lum.bytes, lum.width, lum.height)
                    if (s == expected) scannerOk += name else if (s != null) misreads += "scanner:$name"
                }
                assertEquals("$set ${rotation.toInt()} misreads", emptyList<String>(), misreads)
                rows += listOf(
                    "QR_BLACKBOX",
                    set,
                    rotation.toInt().toString(),
                    "plain:${plainOk.size}/${asciiImages.size}:${plainOk.joinToString(",")}",
                    "scanner:${scannerOk.size}/${asciiImages.size}:${scannerOk.joinToString(",")}",
                ).joinToString("\t")
            }
        }

        // 7. ScanSession progress, stray-frame ignore, invalidation & clearStale behaviour (locks R-023)
        val kat06LowFrames = PSBTQREncoder.urFrames(b64Decode(KatKit.case("kat-06").signedPsbt!!), QRDensity.LOW)
        val s1 = ScanSession()
        val u0 = s1.receive(kat06LowFrames[0]) as ScanSession.Update.Progress
        val stray = s1.receive("hello-not-ur")
        assertEquals(ScanSession.Update.Ignored, stray)
        s1.reset()
        val afterReset = s1.receive("hello-not-ur") as ScanSession.Update.Complete
        assertEquals(ScannedPayload.Invalid(InvalidKind.NOT_A_PSBT, ScanPayloadClassifier.NOT_A_PSBT), afterReset.payload)

        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val slow = ScanSession(onDecode = {
            entered.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
        })
        val g1 = slow.invalidate()
        var staleUpdate: ScanSession.Update? = null
        val t = thread { staleUpdate = slow.receive(kat06LowFrames[0], g1) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val g2 = slow.invalidate()
        release.countDown()
        t.join(5_000)
        assertEquals(ScanSession.Update.Ignored, staleUpdate)
        assertEquals(ScanSession.Update.Ignored, slow.receive(kat06LowFrames[1], g1))
        val activeAfter = slow.receive("hello", g2) as ScanSession.Update.Complete
        assertEquals(ScannedPayload.Invalid(InvalidKind.NOT_A_PSBT, ScanPayloadClassifier.NOT_A_PSBT), activeAfter.payload)

        // clearStale must not disturb newer active generation
        val s2 = ScanSession()
        val a1 = s2.invalidate()
        assertTrue(s2.receive(kat06LowFrames[0], a1) is ScanSession.Update.Progress)
        s2.invalidate()
        val a2 = s2.invalidate()
        val a2Prog = s2.receive(kat06LowFrames[0], a2) as ScanSession.Update.Progress
        s2.clearStale()
        assertEquals(ScanSession.Update.Ignored, s2.receive("stray", a2))

        rows += listOf(
            "SCAN_SESSION",
            "progress0=${u0.percent}:${escape(u0.label)}",
            "stray=Ignored",
            "reset=${escape((afterReset.payload as ScannedPayload.Invalid).reason)}",
            "invalidate=Ignored",
            "clearStalePreservesActive=${a2Prog.percent}",
        ).joinToString("\t")

        return rows
    }

    @Test
    fun qrFramesModulesDrawingsBlackBoxAndFountainMatchStage0Corpus() {
        assertMatchesGolden("qr-corpus.tsv", computeRows())
    }
}
