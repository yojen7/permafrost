package io.github.yojen7.permafrost.secp256k1

import io.github.yojen7.permafrost.vendortest.kotlintest.assertContentEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFailsWith
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFalse
import io.github.yojen7.permafrost.vendortest.kotlintest.assertTrue
import org.junit.Test
import java.io.File

/**
 * A context that is not returned to the caller is destroyed, including when seeding or
 * randomizing throws. The success path is [ContextRandomizeTest].
 */
class ContextDestroyOnFailureTest {

    companion object {
        init {
            loadSecp256k1JniForTest()
        }
    }

    @Test
    fun aThrowWhileSeedingDestroysTheContextAndWipesTheSeed() {
        var destroyed = 0L
        lateinit var seed: ByteArray
        val thrown = assertFailsWith<IllegalStateException> {
            Secp256k1Context.contextKeptOnlyWhenRandomized(
                create = { 42L },
                fillSeed = {
                    it[0] = 9
                    seed = it
                    throw IllegalStateException("rng")
                },
                randomize = { _, _ -> 1 },
                destroy = { destroyed = it },
            )
        }
        assertEquals("rng", thrown.message)
        assertEquals(42L, destroyed)
        assertContentEquals(ByteArray(32), seed)
    }

    @Test
    fun aThrowFromRandomizeDestroysTheContextAndWipesTheSeed() {
        var destroyed = 0L
        lateinit var seed: ByteArray
        assertFailsWith<Secp256k1Exception> {
            Secp256k1Context.contextKeptOnlyWhenRandomized(
                create = { 11L },
                fillSeed = {
                    it.fill(4)
                    seed = it
                },
                randomize = { _, _ -> throw Secp256k1Exception("bad seed") },
                destroy = { destroyed = it },
            )
        }
        assertEquals(11L, destroyed)
        assertContentEquals(ByteArray(32), seed)
    }

    @Test
    fun aFailedRandomizeDestroysTheContext() {
        var destroyed = 0L
        val result = Secp256k1Context.contextKeptOnlyWhenRandomized(
            create = { 7L },
            fillSeed = { it[0] = 1 },
            randomize = { _, seed -> if (seed[0] == 1.toByte()) 0 else 1 },
            destroy = { destroyed = it },
        )
        assertEquals(0L, result)
        assertEquals(7L, destroyed)
    }

    @Test
    fun aRandomizedContextIsKeptAndTheSeedIsWiped() {
        var destroyed = false
        lateinit var seed: ByteArray
        val result = Secp256k1Context.contextKeptOnlyWhenRandomized(
            create = { 9L },
            fillSeed = {
                it.fill(5)
                seed = it
            },
            randomize = { _, seen -> if (seen[0] == 5.toByte()) 1 else 0 },
            destroy = { destroyed = true },
        )
        assertEquals(9L, result)
        assertFalse(destroyed)
        assertContentEquals(ByteArray(32), seed)
    }

    @Test
    fun noContextIsNotDestroyed() {
        var destroyed = false
        val result = Secp256k1Context.contextKeptOnlyWhenRandomized(
            create = { 0L },
            fillSeed = { throw IllegalStateException("unused") },
            randomize = { _, _ -> throw IllegalStateException("unused") },
            destroy = { destroyed = true },
        )
        assertEquals(0L, result)
        assertFalse(destroyed)
    }

    @Test
    fun theAppCreatesItsContextOnThatPath() {
        val src = File("src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1Context.kt")
            .readText(Charsets.UTF_8)
        val from = src.indexOf("private fun createRandomized()")
        val to = src.indexOf("internal fun contextKeptOnlyWhenRandomized")
        assertTrue(from >= 0 && to > from, "createRandomized before the helper")
        val caller = src.substring(from, to)
        assertTrue(caller.contains("contextKeptOnlyWhenRandomized("), caller)
        // Without these two nothing else would fail: a signature is the same whatever the seed
        assertTrue(caller.contains("SecureRandom().nextBytes(it)"), caller)
        assertTrue(caller.contains("secp256k1_context_randomize(ctx, seed)"), caller)
        assertTrue(caller.contains("secp256k1_context_destroy(it)"), caller)
    }
}
