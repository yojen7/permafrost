package io.github.yojen7.permafrost.core.qr.ur

import io.github.yojen7.permafrost.core.qr.UrTestFrames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Permafrost's: the fountain decoder takes the parts as equations. Parts that contradict each other
 * fail the message, whatever the order; what it decodes agrees with every part it took; and what it
 * keeps never outgrows the message (FINDINGS.md U08-5 and U08-6; the audit's
 * U08BcurLibraryTest.u08_5_* and u08_6_*).
 */
class FountainConsistencyTest {

    /** A 3-fragment message, and sequence numbers whose parts cover two fragments. */
    private class Fixture {
        val message = ByteArray(30) { (it * 7 + 3).toByte() }
        val encoder = TestUtils.MixingEncoder(message, 10, 10)
        val fragments = encoder.fragments
        val checksum = encoder.checksum
        private val chooser = FragmentChooser(3)

        init {
            assertEquals(3, encoder.seqLen)
        }

        fun indexes(seqNum: Long) = chooser.choose(seqNum, checksum).toList()

        /** The first sequence number above 3 whose part covers exactly [set], listed as [order] if given. */
        fun seqNumFor(set: Set<Int>, order: List<Int>? = null): Long =
            (4L..200_000L).first { indexes(it).let { i -> i.toSet() == set && (order == null || i == order) } }

        fun part(seqNum: Long, data: ByteArray) = FountainPart(seqNum, 3, message.size, checksum, data)

        fun simple(i: Int) = part(i + 1L, fragments[i])

        /** The honest part for [seqNum]: the XOR of its fragments. */
        fun honest(seqNum: Long) = part(seqNum, indexes(seqNum).map { fragments[it] }.reduce(UrTestFrames::xor))
    }

    /** What [parts] give, fed in order: the decoder, and the parts it took before it finished. */
    private fun decode(parts: List<FountainPart>): Pair<FountainDecoder, List<FountainPart>> {
        val decoder = FountainDecoder()
        val taken = mutableListOf<FountainPart>()
        for (part in parts) {
            if (decoder.result != null) break
            if (decoder.receive(part)) taken += part
        }
        return decoder to taken
    }

    private val FountainDecoder.message get() = (result as? FountainDecoder.Result.Complete)?.message
    private val FountainDecoder.failed get() = result is FountainDecoder.Result.Failed

    /** True if [message] is what every part in [taken] says. */
    private fun agrees(message: ByteArray, taken: List<FountainPart>, f: Fixture): Boolean {
        val fragments = Fountain.fragments(message, 10)
        return taken.all { p -> f.indexes(p.seqNum).map { fragments[it] }.reduce(UrTestFrames::xor).contentEquals(p.data) }
    }

    private fun <T> permutations(list: List<T>): List<List<T>> =
        if (list.size <= 1) listOf(list) else list.indices.flatMap { i -> permutations(list - list[i]).map { listOf(list[i]) + it } }

    @Test
    fun honestRedundantPartsInEitherOrderDecode() {
        val f = Fixture()
        val a = f.seqNumFor(setOf(0, 1), listOf(0, 1))
        val b = f.seqNumFor(setOf(0, 1), listOf(1, 0))
        for (order in permutations(listOf(f.honest(a), f.honest(b), f.simple(0), f.simple(2)))) {
            val (decoder, _) = decode(order)
            assertArrayEquals(f.message, decoder.message)
        }
    }

    /**
     * The same two fragments, listed in two orders, with data one bit apart: bcur-kotlin keyed parts
     * by the list, so it never saw them as the same set. Now, once both are taken, the message fails;
     * in no order is it decoded to bytes a part it took disagrees with.
     */
    @Test
    fun aPartThatContradictsAKnownSetFailsTheMessageInAnyOrder() {
        val f = Fixture()
        val a = f.seqNumFor(setOf(0, 1), listOf(0, 1))
        val b = f.seqNumFor(setOf(0, 1), listOf(1, 0))
        val honestB = f.honest(b).data
        for (flip in listOf(byteArrayOf(1) + ByteArray(9), UrTestFrames.crcPreservingDelta(30, 10).copyOfRange(10, 20))) {
            val bad = f.part(b, UrTestFrames.xor(honestB, flip))
            val frames = listOf(f.honest(a), bad, f.simple(0), f.simple(2))
            val outcomes = permutations(frames).map { order ->
                val (decoder, taken) = decode(order)
                decoder.message?.let { assertTrue("decoded against a part it took", agrees(it, taken, f)) }
                if (taken.containsAll(listOf(frames[0], bad))) assertTrue("both taken: $taken", decoder.failed)
                if (decoder.failed) "failed" else if (decoder.message != null) "decoded" else "incomplete"
            }
            println("flip ${flip.toList()}: ${outcomes.groupingBy { it }.eachCount()}")
        }
    }

    @Test
    fun aSimplePartRepeatedWithOtherDataFailsTheMessage() {
        val f = Fixture()
        val decoder = FountainDecoder()
        assertTrue(decoder.receive(f.simple(0)))
        assertTrue(decoder.receive(f.part(1, ByteArray(10) { 0x55 })))
        assertEquals(FountainDecoder.Result.Failed(UrDecoder.Failure.CONTRADICTION), decoder.result)
        // and nothing completes it afterwards
        decoder.receive(f.simple(1))
        decoder.receive(f.simple(2))
        assertTrue(decoder.failed)
    }

    /**
     * A part whose fragments are all known must agree with them. bcur-kotlin reduced such a part to
     * one with no fragments and kept its leftover bytes, then XORed them into every later part: here
     * into fragment 2, which that part doesn't cover. With a leftover that keeps the CRC-32, the
     * message decoded, wrong.
     */
    @Test
    fun aPartWhoseFragmentsAreKnownMustAgreeWithThem() {
        val f = Fixture()
        val g = UrTestFrames.crcPreservingDelta(30, 20).copyOfRange(20, 30)
        val s01 = f.seqNumFor(setOf(0, 1))
        val s12 = f.seqNumFor(setOf(1, 2))
        val frames = listOf(f.simple(0), f.simple(1), f.part(s01, UrTestFrames.xor(f.honest(s01).data, g)), f.honest(s12))
        val (decoder, _) = decode(frames)
        assertEquals("decoded: ${decoder.message?.toList()}", FountainDecoder.Result.Failed(UrDecoder.Failure.CONTRADICTION), decoder.result)
    }

    /**
     * With one fragment never sent, a message never completes, however many parts come: bcur-kotlin
     * kept every part it couldn't reduce, and each new one cost more. The decoder keeps one
     * equation per fragment at most.
     */
    @Test
    fun whatIsKeptNeverOutgrowsTheMessage() {
        val message = ByteArray(100).also { Random(5).nextBytes(it) }
        val encoder = TestUtils.MixingEncoder(message, 1, 1)
        assertEquals(100, encoder.seqLen)
        val chooser = FragmentChooser(100)
        val parts = generateSequence(101L) { it + 1 }
            .filter { chooser.choose(it, encoder.checksum).let { i -> i.size >= 2 && 99 !in i } }
            .take(1_000).map { encoder.part(it) }.toList()
        val decoder = FountainDecoder()
        assertTrue(decoder.receive(encoder.part(1)))
        val times = parts.map { val t = System.nanoTime(); assertTrue(decoder.receive(it)); System.nanoTime() - t }
        assertNull(decoder.result)
        val held = heldItems(decoder)
        println("held after ${parts.size + 1} parts: $held; mean us per part, first 100 ${times.take(100).average() / 1e3}, last 100 ${times.takeLast(100).average() / 1e3}")
        assertTrue("$held items held for a 100-fragment message", held <= 100)
        assertTrue(decoder.known <= 99)
    }

    /** The parts, indexes and hashes [decoder] holds: the sizes of its collections and arrays. */
    private fun heldItems(decoder: FountainDecoder): Int = decoder.javaClass.declaredFields.sumOf { field ->
        field.isAccessible = true
        when (val v = field.get(decoder)) {
            is Map<*, *> -> v.size
            is Collection<*> -> v.size
            is Array<*> -> v.count { it != null }
            else -> 0
        }
    }
}
