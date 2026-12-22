package io.github.yojen7.permafrost.core.qr

import io.github.yojen7.permafrost.core.qr.QRFrameAssembler.FrameResult
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.Base64
import java.util.Random

/**
 * BC-UR scans as the camera delivers them, through [QRFrameAssembler]: frames in any order, seen
 * again, or joined mid-animation complete to exactly the bytes sent, fountain parts included; and
 * a frame that is cut short, damaged, or from another animation adds nothing to the scan.
 *
 * The frames come from the KAT kit's own BC-UR encoder (resources qr/kat06-ur-frames.txt) and from
 * Permafrost's ([PSBTQREncoder.urFrames]).
 */
class UrDecodingTest {

    private val kit: Map<String, List<String>> = Files.readAllLines(QrTestImages.resource("kat06-ur-frames.txt"))
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .groupBy({ it.substringBefore(' ') }, { it.substringAfter(' ') })

    private val kat06 = Base64.getDecoder().decode(kit.getValue("psbt").single())
    private val kat06Signed = Base64.getDecoder().decode(QrEncoderIdentityTest.KAT06_SIGNED)

    /** The bytes a UR scan carries. */
    private fun AssembledQR.bytes(): ByteArray? = (this as AssembledQR.Ur).ur.bytes()

    /** Feeds [frames] in order and returns the scan they complete, or null; fails on a [FrameResult.Failed]. */
    private fun join(frames: List<String>, assembler: QRFrameAssembler = QRFrameAssembler()): AssembledQR? {
        for (frame in frames) {
            when (val result = assembler.receive(frame)) {
                is FrameResult.Complete -> return result.payload
                is FrameResult.Failed -> throw AssertionError("the scan failed: $result")
                else -> {}
            }
        }
        return null
    }

    private fun assertJoinsTo(expected: ByteArray, frames: List<String>, label: String) {
        val joined = join(frames) ?: throw AssertionError("$label: the frames never completed")
        assertArrayEquals(label, expected, joined.bytes())
    }

    /** The orders a camera may see an animation in: as shown, reversed, from each frame on (looping), shuffled, every frame twice. */
    private fun orders(frames: List<String>): Map<String, List<String>> {
        val random = Random(20261212L)
        return buildMap {
            put("in order", frames)
            put("reversed", frames.reversed())
            for (start in frames.indices) put("looping from frame ${start + 1}", frames.drop(start) + frames.take(start))
            repeat(20) { put("shuffle $it", frames.shuffled(random)) }
            put("every frame twice", frames.flatMap { listOf(it, it) })
            put("all twice, shuffled", (frames + frames).shuffled(random))
        }
    }

    // ==================== Complete, in any order ====================

    @Test
    fun theKitsFramesJoinToItsPsbtInAnyOrder() {
        for (set in listOf("frame", "low")) {
            for ((label, frames) in orders(kit.getValue(set))) assertJoinsTo(kat06, frames, "$set, $label")
        }
        val single = join(kit.getValue("single"))!!
        assertArrayEquals(kat06, single.bytes())
        // and the classifier takes it as the PSBT it is
        assertEquals(ScannedPayload.Psbt(kat06), ScanPayloadClassifier.classify(single))
    }

    /**
     * The fountain's mixed parts: with any one pure part never seen, the kit's mixed parts make up
     * for it (they determine every fragment), and the scan is exactly the PSBT.
     */
    @Test
    fun withAPurePartMissingTheMixedPartsGiveThePsbt() {
        for (set in listOf("frame", "low")) {
            val frames = kit.getValue(set)
            val seqLen = frames.first().split('/')[1].substringAfter('-').toInt()
            for (missing in 0 until seqLen) {
                for ((label, order) in orders(frames.filterIndexed { i, _ -> i != missing })) {
                    assertJoinsTo(kat06, order, "$set without part ${missing + 1}, $label")
                }
            }
        }
    }

    @Test
    fun theAppsOwnFramesJoinInAnyOrder() {
        for ((name, psbt) in listOf("kat06 signed" to kat06Signed, "large" to QrEncoderIdentityTest.LARGE_PSBT)) {
            for (density in QRDensity.entries) {
                for ((label, frames) in orders(PSBTQREncoder.urFrames(psbt, density))) {
                    assertJoinsTo(psbt, frames, "$name, $density, $label")
                }
            }
        }
    }

    /** Longer PSBTs' frames are in encoder-golden.txt and qr-corpus.tsv. */
    @Test
    fun aPsbtThatFitsOneFrameIsTheSameSinglePartUrAtEveryDensity() {
        val small = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()) + ByteArray(40) { it.toByte() }
        val ur = "UR:CRYPTO-PSBT/HDDPJOJKIDJYZMAEADAOAXAAAHAMATAYASBKBDBNBTBABSBEBYBGBWBBBZCMCHCSCFCYCWCECACKCTCXCLCPCNDKDADSDIASHTWTLU"
        for (density in QRDensity.entries) assertEquals(listOf(ur), PSBTQREncoder.urFrames(small, density))
    }

    // ==================== Refused, and the scan goes on ====================

    @Test
    fun framesOfAnotherAnimationAreNotJoined() {
        // The same type, another PSBT: the scan finishes with the one it started on
        val other = PSBTQREncoder.urFrames(QrEncoderIdentityTest.LARGE_PSBT, QRDensity.LOW)
        val kitFrames = kit.getValue("low")
        val interleaved = kitFrames.zip(other).flatMap { (a, b) -> listOf(a, b) } + kitFrames
        assertJoinsTo(kat06, interleaved, "kit first")
        val otherFirst = other.zip(kitFrames).flatMap { (a, b) -> listOf(a, b) } + other
        assertJoinsTo(QrEncoderIdentityTest.LARGE_PSBT, otherFirst, "other first")

        // The same PSBT in another animation (other fragments): its frames are ignored too
        val assembler = QRFrameAssembler()
        assertTrue(assembler.receive(kitFrames[0]) is FrameResult.Progress)
        for (frame in kit.getValue("frame")) assertEquals(FrameResult.Ignored, assembler.receive(frame))
        assertArrayEquals(kat06, join(kitFrames.drop(1), assembler)!!.bytes())
    }

    @Test
    fun aFrameCutShortOrDamagedAddsNothing() {
        val frames = kit.getValue("low")
        val first = frames[0]
        val damaged = listOf(
            first.dropLast(2),                       // the Bytewords checksum cut
            first.dropLast(9),                       // an odd number of letters
            first.substring(0, first.indexOf('/', 15) + 9),
            first.replaceRange(60, 61, if (first[60] == 'A') "B" else "A"),
            first.substringBeforeLast('/'),           // no body
        )
        for (frame in damaged) {
            val assembler = QRFrameAssembler()
            assertEquals(frame, FrameResult.Ignored, assembler.receive(frame))
            // Neither locked into the UR nor counted: the real frames join from scratch
            assertArrayEquals(kat06, join(frames, assembler)!!.bytes())
        }
        // Mid-scan the same frames are ignored and the scan goes on
        val assembler = QRFrameAssembler()
        assertTrue(assembler.receive(frames[1]) is FrameResult.Progress)
        for (frame in damaged) assertEquals(frame, FrameResult.Ignored, assembler.receive(frame))
        assertArrayEquals(kat06, join(frames, assembler)!!.bytes())

        // A single-part UR cut short is no UR at all
        val single = kit.getValue("single").single()
        assertEquals(FrameResult.Ignored, QRFrameAssembler().receive(single.dropLast(4)))
    }
}
