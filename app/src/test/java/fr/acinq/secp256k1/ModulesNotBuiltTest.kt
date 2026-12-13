package fr.acinq.secp256k1

import org.junit.Test

/**
 * Permafrost builds libsecp256k1 with only the modules its signer uses (app/src/secp256k1/
 * CMakeLists.txt). The wrapper keeps every method bitcoin-kmp links to, so a call into a module
 * that is not built still binds; it must throw [Secp256k1Exception], saying which module, and
 * never reach a function the library doesn't have. Each call here has valid arguments, so the
 * wrapper's own argument checks pass and the JNI function is what answers.
 *
 * These stand in for secp256k1-kmp's own tests of those modules, which left Secp256k1Test with
 * them.
 */
class ModulesNotBuiltTest {

    private val key = Hex.decode("67e56582298859ddae725f972992a07c6c4fb9f62a8fff58ce3ca926a1063530")
    private val publicKey = Secp256k1.pubkeyCreate(key)
    private val message = Hex.decode("cf80cd8aed482d5d1527d7dc72fceff84e6326592848447d2dc0b0e87dfc9a90")

    private fun notBuilt(module: String, call: () -> Any) {
        val thrown = assertFailsWith<Secp256k1Exception> { call() }
        assertEquals("libsecp256k1's $module module is not built into Permafrost", thrown.message)
    }

    @Test
    fun `ECDH is not built`() {
        notBuilt("ECDH") { Secp256k1.ecdh(key, publicKey) }
        notBuilt("ECDH") { Secp256k1.ecdhRaw(key, publicKey) }
    }

    @Test
    fun `public key recovery is not built`() {
        val signature = Secp256k1.sign(message, key)
        notBuilt("recovery") { Secp256k1.ecdsaRecover(signature, message, 0) }
    }

    @Test
    fun `what is built still works beside them`() {
        assertTrue(Secp256k1.verify(Secp256k1.sign(message, key), message, publicKey))
    }
}
