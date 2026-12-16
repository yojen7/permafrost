package io.github.yojen7.permafrost.secp256k1

import java.lang.reflect.Modifier
import org.junit.Test

class NativeReachabilityTest {
    companion object {
        init {
            loadSecp256k1JniForTest()
        }
    }

    private val kept = setOf(
        "secp256k1_context_create",
        "secp256k1_context_destroy",
        "secp256k1_context_randomize",
        "secp256k1_ec_seckey_verify",
        "secp256k1_ec_pubkey_parse",
        "secp256k1_ec_pubkey_create",
        "secp256k1_ecdsa_sign",
        "secp256k1_ecdsa_verify",
        "secp256k1_ecdsa_signature_normalize",
        "secp256k1_ec_seckey_tweak_add",
        "secp256k1_ec_pubkey_combine",
        "secp256k1_compact_to_der",
        "secp256k1_der_to_compact",
    )

    private val removed = setOf(
        "secp256k1_ec_seckey_negate",
        "secp256k1_ec_pubkey_negate",
        "secp256k1_ec_seckey_tweak_mul",
        "secp256k1_ec_pubkey_tweak_add",
        "secp256k1_ec_pubkey_tweak_mul",
        "secp256k1_ecdh",
        "secp256k1_ecdh_raw",
        "secp256k1_ecdsa_recover",
        "secp256k1_schnorrsig_sign",
        "secp256k1_schnorrsig_verify",
        "secp256k1_musig_nonce_gen",
        "secp256k1_musig_nonce_gen_counter",
        "secp256k1_musig_nonce_agg",
        "secp256k1_musig_pubkey_agg",
        "secp256k1_musig_pubkey_ec_tweak_add",
        "secp256k1_musig_pubkey_xonly_tweak_add",
        "secp256k1_musig_nonce_process",
        "secp256k1_musig_partial_sign",
        "secp256k1_musig_partial_sig_verify",
        "secp256k1_musig_partial_sig_agg",
    )

    private val key = Hex.decode("67e56582298859ddae725f972992a07c6c4fb9f62a8fff58ce3ca926a1063530")
    private val message = Hex.decode("cf80cd8aed482d5d1527d7dc72fceff84e6326592848447d2dc0b0e87dfc9a90")

    @Test
    fun nativeDeclarationsAreExactlyTheRuntimeSet() {
        val actual = Secp256k1CFunctions::class.java.declaredMethods
            .filter { Modifier.isNative(it.modifiers) }
            .map { it.name }
            .toSet()
        assertEquals(kept, actual)
        assertEquals(33, kept.size + removed.size)
        assertTrue(kept.intersect(removed).isEmpty())
    }

    @Test
    fun everyKeptEntryPointWorksAndUnreachableBuiltInsFailClosed() {
        val context = Secp256k1CFunctions.secp256k1_context_create(
            Secp256k1CFunctions.SECP256K1_CONTEXT_SIGN or Secp256k1CFunctions.SECP256K1_CONTEXT_VERIFY,
        )
        assertTrue(context != 0L)
        try {
            assertEquals(1, Secp256k1CFunctions.secp256k1_context_randomize(context, ByteArray(32) { it.toByte() }))
            assertEquals(1, Secp256k1CFunctions.secp256k1_ec_seckey_verify(context, key))
            val publicKey = Secp256k1CFunctions.secp256k1_ec_pubkey_create(context, key)
            assertContentEquals(publicKey, Secp256k1CFunctions.secp256k1_ec_pubkey_parse(context, publicKey))
            val signature = Secp256k1CFunctions.secp256k1_ecdsa_sign(context, message, key, null)
            assertEquals(1, Secp256k1CFunctions.secp256k1_ecdsa_verify(context, signature, message, publicKey))
            val normalized = ByteArray(64)
            Secp256k1CFunctions.secp256k1_ecdsa_signature_normalize(context, signature, normalized)
            assertContentEquals(signature, normalized)
            assertContentEquals(signature, Secp256k1CFunctions.secp256k1_der_to_compact(context, Secp256k1CFunctions.secp256k1_compact_to_der(context, signature)))
            assertTrue(Secp256k1CFunctions.secp256k1_ec_seckey_tweak_add(context, key, ByteArray(32).also { it[31] = 1 }).contentEquals(
                Hex.decode("67e56582298859ddae725f972992a07c6c4fb9f62a8fff58ce3ca926a1063531"),
            ))
            assertEquals(65, Secp256k1CFunctions.secp256k1_ec_pubkey_combine(context, arrayOf(publicKey, publicKey)).size)
        } finally {
            Secp256k1CFunctions.secp256k1_context_destroy(context)
        }

        val publicKey = Secp256k1.pubkeyCreate(key)
        val tweak = ByteArray(32).also { it[31] = 1 }
        for ((name, call) in listOf(
            "privKeyNegate" to { Secp256k1.privKeyNegate(key) },
            "pubKeyNegate" to { Secp256k1.pubKeyNegate(publicKey) },
            "privKeyTweakMul" to { Secp256k1.privKeyTweakMul(key, tweak) },
            "pubKeyTweakAdd" to { Secp256k1.pubKeyTweakAdd(publicKey, tweak) },
            "pubKeyTweakMul" to { Secp256k1.pubKeyTweakMul(publicKey, tweak) },
        )) {
            val thrown = assertFailsWith<Secp256k1Exception> { call() }
            assertEquals("Secp256k1.$name is not available in Permafrost", thrown.message)
        }
    }
}
