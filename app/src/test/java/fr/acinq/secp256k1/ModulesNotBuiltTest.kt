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
    fun `MuSig is not built`() {
        val cache = ByteArray(Secp256k1.MUSIG2_PUBLIC_KEYAGG_CACHE_SIZE)
        val session = ByteArray(Secp256k1.MUSIG2_PUBLIC_SESSION_SIZE)
        val publicNonce = ByteArray(Secp256k1.MUSIG2_PUBLIC_NONCE_SIZE)
        // A secret nonce that passes the wrapper's own check (its marker, then the public key's coordinates)
        val secretNonce = ByteArray(Secp256k1.MUSIG2_SECRET_NONCE_SIZE)
        Hex.decode("220edcf1").copyInto(secretNonce)
        publicKey.copyOfRange(1, 33).reversedArray().copyInto(secretNonce, 68)
        publicKey.copyOfRange(33, 65).reversedArray().copyInto(secretNonce, 100)

        notBuilt("MuSig") { Secp256k1.musigNonceGen(ByteArray(32), key, publicKey, null, null, null) }
        notBuilt("MuSig") { Secp256k1.musigNonceGenCounter(1uL, key, null, null, null) }
        notBuilt("MuSig") { Secp256k1.musigNonceAgg(arrayOf(publicNonce)) }
        notBuilt("MuSig") { Secp256k1.musigPubkeyAgg(arrayOf(publicKey), null) }
        notBuilt("MuSig") { Secp256k1.musigPubkeyTweakAdd(cache, ByteArray(32)) }
        notBuilt("MuSig") { Secp256k1.musigPubkeyXonlyTweakAdd(cache, ByteArray(32)) }
        notBuilt("MuSig") { Secp256k1.musigNonceProcess(publicNonce, message, cache) }
        notBuilt("MuSig") { Secp256k1.musigPartialSign(secretNonce, key, cache, session) }
        notBuilt("MuSig") { Secp256k1.musigPartialSigVerify(ByteArray(32), publicNonce, publicKey, cache, session) }
        notBuilt("MuSig") { Secp256k1.musigPartialSigAgg(session, arrayOf(ByteArray(32))) }
    }

    @Test
    fun `Schnorr signatures are not built`() {
        notBuilt("Schnorr signature") { Secp256k1.signSchnorr(message, key, null) }
        notBuilt("Schnorr signature") { Secp256k1.signSchnorr(message, key, ByteArray(32)) }
        notBuilt("Schnorr signature") { Secp256k1.verifySchnorr(ByteArray(64), message, publicKey.copyOfRange(1, 33)) }
    }

    @Test
    fun `what is built still works beside them`() {
        assertTrue(Secp256k1.verify(Secp256k1.sign(message, key), message, publicKey))
    }
}
