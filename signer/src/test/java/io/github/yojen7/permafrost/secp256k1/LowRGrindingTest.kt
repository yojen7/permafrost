package io.github.yojen7.permafrost.secp256k1

import io.github.yojen7.permafrost.vendortest.kotlintest.assertContentEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFalse
import io.github.yojen7.permafrost.vendortest.kotlintest.assertTrue
import kotlin.random.Random
import org.junit.Test

class LowRGrindingTest {
    companion object {
        init {
            loadSecp256k1JniForTest()
        }
    }

    private data class Vector(val name: String, val key: ByteArray, val message: ByteArray, val counter: String, val signature: ByteArray)

    private val rows = checkNotNull(javaClass.getResourceAsStream("/low-r-vectors.tsv")).bufferedReader().use { reader ->
        reader.readLines().filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
            val (name, key, message, counter, signature) = line.split('\t')
            Vector(name, Hex.decode(key), Hex.decode(message), counter, Hex.decode(signature))
        }
    }

    private fun rows(name: String) = rows.filter { it.name == name }
    private fun row(name: String, counter: String) = rows(name).single { it.counter == counter }
    private fun ground(name: String) = rows("${name}-ground").single()

    private fun counterData(counter: Int, littleEndian: Boolean = true): ByteArray {
        val data = ByteArray(32)
        for (i in 0..3) {
            val shift = if (littleEndian) 8 * i else 8 * (3 - i)
            data[i] = (counter ushr shift).toByte()
        }
        return data
    }

    private fun raw(vector: Vector, counter: Int? = null, littleEndian: Boolean = true): ByteArray =
        Secp256k1CFunctions.secp256k1_ecdsa_sign(
            Secp256k1Context.getContext(), vector.message, vector.key,
            counter?.let { counterData(it, littleEndian) },
        )

    private fun raw(vector: Vector, counter: String): ByteArray = when (counter) {
        "none" -> raw(vector)
        "zero" -> raw(vector, 0)
        else -> raw(vector, counter.toInt())
    }

    private fun referenceGrind(vector: Vector, firstCounter: Int? = null, littleEndian: Boolean = true): ByteArray {
        var signature = firstCounter?.let { raw(vector, it, littleEndian) } ?: raw(vector)
        var counter = firstCounter?.plus(1) ?: 1
        while (signature[0].toInt() and 0x80 != 0) {
            signature = raw(vector, counter++, littleEndian)
        }
        return signature
    }

    @Test
    fun randomSignaturesAreLowRDeterministicAndMatchTheReferenceLoop() {
        val random = Random(0x5ec256)
        repeat(256) { round ->
            var key = random.nextBytes(32)
            while (!Secp256k1.secKeyVerify(key)) key = random.nextBytes(32)
            val message = random.nextBytes(32)
            val vector = Vector("random-$round", key, message, "", ByteArray(0))
            val signature = Secp256k1.sign(message, key)
            assertTrue(signature[0].toInt() and 0x80 == 0, "high R at round $round")
            assertContentEquals(signature, Secp256k1.sign(message, key), "not deterministic at round $round")
            assertContentEquals(referenceGrind(vector), signature, "wrong grind at round $round")
            val pub = Secp256k1.pubkeyCreate(key)
            assertTrue(Secp256k1.verify(signature, message, pub), "invalid signature at round $round")
            val decoded = Secp256k1.der2compact(Secp256k1.compact2der(signature))
            assertContentEquals(signature, decoded, "DER round trip at round $round")
            assertTrue(Secp256k1.verify(decoded, message, pub), "invalid DER round trip at round $round")
        }
    }

    @Test
    fun independentCounterVectorsMatchNativeRfc6979AndPublicSigning() {
        for (name in listOf("already-low", "counter-three", "zero-low")) {
            for (vector in rows(name)) {
                assertContentEquals(vector.signature, raw(vector, vector.counter), "${vector.name} ${vector.counter}")
            }
            val vector = rows(name).first()
            assertContentEquals(ground(name).signature, Secp256k1.sign(vector.message, vector.key), name)
        }
    }

    @Test
    fun anAlreadyLowRFirstAttemptKeepsItsMainSignature() {
        val vector = rows("already-low").first()
        val first = raw(vector)
        assertContentEquals(row("already-low", "none").signature, first)
        assertContentEquals(first, Secp256k1.sign(vector.message, vector.key))
    }

    @Test
    fun brokenGrindingVariantsProduceDifferentAnswers() {
        val counterThree = rows("counter-three").first()
        val expectedThree = ground("counter-three").signature
        val noGrinding = raw(counterThree)
        assertTrue(noGrinding[0].toInt() and 0x80 != 0)
        assertFalse(expectedThree.contentEquals(noGrinding))
        assertFalse(expectedThree.contentEquals(referenceGrind(counterThree, littleEndian = false)))

        val zeroLow = rows("zero-low").first()
        val expectedZeroLow = ground("zero-low").signature
        val zeroStart = referenceGrind(zeroLow, firstCounter = 0)
        assertTrue(zeroStart[0].toInt() and 0x80 == 0)
        assertFalse(expectedZeroLow.contentEquals(zeroStart))

        val alreadyLow = rows("already-low").first()
        val withoutNoDataTry = referenceGrind(alreadyLow, firstCounter = 1)
        assertTrue(withoutNoDataTry[0].toInt() and 0x80 == 0)
        assertFalse(ground("already-low").signature.contentEquals(withoutNoDataTry))
    }
}
