package io.github.yojen7.permafrost.secp256k1

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/**
 * Permafrost randomizes its secp256k1 context ([Secp256k1Context]). Randomizing blinds the
 * secret-key multiplications; it must not change a single result.
 */
class ContextRandomizeTest {

    companion object {
        init {
            loadSecp256k1JniForTest()
        }
    }

    private val flags = Secp256k1CFunctions.SECP256K1_CONTEXT_SIGN or Secp256k1CFunctions.SECP256K1_CONTEXT_VERIFY
    private val key = Hex.decode("67e56582298859ddae725f972992a07c6c4fb9f62a8fff58ce3ca926a1063530")
    private val message = Hex.decode("cf80cd8aed482d5d1527d7dc72fceff84e6326592848447d2dc0b0e87dfc9a90")

    /** RFC 6979 signature of [message] with [key]: the vector of Secp256k1Test.createEcdsaSignature */
    private val signature = Hex.decode(
        "182a108e1448dc8f1fb467d06a0f3bb8ea0533584cb954ef8da112f1d60e39a21c66f36da211c087f3af88b50edf4f9bdaa6cf5fd6817e74dca34db12390c6e9"
    )

    @Test
    fun `a randomized context gives the same public key and the same signature`() {
        val plain = Secp256k1CFunctions.secp256k1_context_create(flags)
        val blinded = Secp256k1CFunctions.secp256k1_context_create(flags)
        try {
            assertTrue(plain != 0L && blinded != 0L)
            for (round in 1..3) {
                // Randomizing again with another seed is allowed, and changes nothing either
                assertEquals(1, Secp256k1CFunctions.secp256k1_context_randomize(blinded, ByteArray(32) { (it * 7 + round).toByte() }))
                assertArrayEquals(signature, Secp256k1CFunctions.secp256k1_ecdsa_sign(plain, message, key, null))
                assertArrayEquals(signature, Secp256k1CFunctions.secp256k1_ecdsa_sign(blinded, message, key, null))
                assertArrayEquals(
                    Secp256k1CFunctions.secp256k1_ec_pubkey_create(plain, key),
                    Secp256k1CFunctions.secp256k1_ec_pubkey_create(blinded, key),
                )
            }
        } finally {
            Secp256k1CFunctions.secp256k1_context_destroy(plain)
            Secp256k1CFunctions.secp256k1_context_destroy(blinded)
        }
    }

    @Test
    fun `the context the app uses is randomized and signs the known signature`() {
        // Secp256k1Context randomizes in its initializer, or has no context at all
        assertTrue(Secp256k1Context.getContext() != 0L)
        assertArrayEquals(signature, Secp256k1.sign(message, key))
    }

    @Test
    fun `a seed that is not 32 bytes is refused`() {
        val ctx = Secp256k1CFunctions.secp256k1_context_create(flags)
        try {
            assertFailsWith<Secp256k1Exception> { Secp256k1CFunctions.secp256k1_context_randomize(ctx, ByteArray(31)) }
            assertFailsWith<Secp256k1Exception> { Secp256k1CFunctions.secp256k1_context_randomize(ctx, ByteArray(33)) }
            assertFailsWith<Secp256k1Exception> { Secp256k1CFunctions.secp256k1_context_randomize(ctx, null) }
            assertFailsWith<Secp256k1Exception> { Secp256k1CFunctions.secp256k1_context_randomize(0L, ByteArray(32)) }
        } finally {
            Secp256k1CFunctions.secp256k1_context_destroy(ctx)
        }
    }
}
