package io.github.yojen7.permafrost.secp256k1

import org.junit.Test

/**
 * Permafrost builds libsecp256k1 with only the modules its signer uses (signer/src/secp256k1/CMakeLists.txt).
 * Nothing of a module that is not built is declared: not in the wrapper, and not as a native method.
 */
class ModulesNotBuiltTest {

    @Test
    fun `no method of a module that is not built is declared`() {
        val notBuilt = listOf("ecdh", "recover", "musig", "schnorr", "ellswift", "xonly", "keypair")
        val declared = (Secp256k1::class.java.methods + Secp256k1Jni::class.java.methods + Secp256k1CFunctions::class.java.declaredMethods)
            .map { it.name }
        assertTrue(declared.any { it == "sign" } && declared.any { it == "secp256k1_ecdsa_sign" })
        assertEquals(emptyList(), declared.filter { name -> notBuilt.any { name.lowercase().contains(it) } })
    }

    @Test
    fun `what is built works`() {
        val key = Hex.decode("67e56582298859ddae725f972992a07c6c4fb9f62a8fff58ce3ca926a1063530")
        val message = Hex.decode("cf80cd8aed482d5d1527d7dc72fceff84e6326592848447d2dc0b0e87dfc9a90")
        assertTrue(Secp256k1.verify(Secp256k1.sign(message, key), message, Secp256k1.pubkeyCreate(key)))
    }
}
