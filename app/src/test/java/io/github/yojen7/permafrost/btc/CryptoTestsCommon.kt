// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import io.github.yojen7.permafrost.secp256k1.Secp256k1Exception
import io.github.yojen7.permafrost.vendortest.kotlintest.*

class CryptoTestsCommon {

    @Test
    fun `import private keys`() {
        // exported from the bitcoin client running in testnet mode
        val address = "mhW1BQDyhbTsnHEuB1n7yuj9V81TbeRfTY"
        val privateKey = "cRp4uUnreGMZN8vB7nQFX6XWMHU5Lc73HMAhmcDEwHfbgRS66Cqp"

        val (version, _) = Base58Check.decode(privateKey)
        assertEquals(Base58.Prefix.SecretKeyTestnet, version)
        val (priv, compressed) = PrivateKey.fromBase58(privateKey, Base58.Prefix.SecretKeyTestnet)
        assertTrue(compressed)
        assertEquals(priv.value, ByteVector32("7e39cf5faec688ce096d40726ec9322fb1f29ea7254f547dad788f9160753587"))
        assertContentEquals(priv.compress(), Hex.decode("7e39cf5faec688ce096d40726ec9322fb1f29ea7254f547dad788f916075358701"))
        val publicKey = priv.publicKey()
        val computedAddress = Base58Check.encode(Base58.Prefix.PubkeyAddressTestnet, publicKey.hash160())
        assertEquals(address, computedAddress)
    }

    @Test
    fun `toString does not leak private key`() {
        val priv = PrivateKey.fromHex("BCF69F7AFF3273B864F9DD76896FACE8E3D3CF69A133585C8177816F14FC9B55")
        assertEquals("<private_key>", priv.toString())
    }

    @Test
    fun `private key compression errors never contain key bytes`() {
        val data = ByteArray(31) { (it + 1).toByte() }
        val error = assertFailsWith<IllegalArgumentException> { PrivateKey.isCompressed(data) }
        assertEquals("invalid private key", error.message)
        assertFalse(error.message!!.contains(Hex.encode(data)))
    }

    @Test
    fun `validate private keys`() {
        val validPrivKey = PrivateKey.fromHex("BCF69F7AFF3273B864F9DD76896FACE8E3D3CF69A133585C8177816F14FC9B55")
        assertTrue(validPrivKey.isValid())
        // Valid private keys must not be 0.
        val zeroPrivKey = PrivateKey.fromHex("0000000000000000000000000000000000000000000000000000000000000000")
        assertFalse(zeroPrivKey.isValid())
        // Valid private keys must be strictly below the curve order.
        val belowCurveOrder = PrivateKey.fromHex("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364140")
        assertTrue(belowCurveOrder.isValid())
        val curveOrder = PrivateKey.fromHex("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141")
        assertFalse(curveOrder.isValid())
        val aboveCurveOrder = PrivateKey.fromHex("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF")
        assertFalse(aboveCurveOrder.isValid())
    }

    @Test
    fun `check generator`() {
        val check = Secp256k1.pubkeyCreate(Hex.decode("0000000000000000000000000000000000000000000000000000000000000001"))
        assertEquals(PublicKey.Generator, PublicKey.parse(check))
    }

    @Test
    fun `generate public keys from private keys`() {
        val privateKey1 = PrivateKey.fromHex("18E14A7B6A307F426A94F8114701E7C8E774E7F9A47E2C2035DB29A206321725")
        val publicKey1 = privateKey1.publicKey()
        assertEquals(publicKey1.value, ByteVector("0250863ad64a87ae8a2fe83c1af1a8403cb53f53e486d8511dad8a04887e5b2352"))

        val privateKey2 = PrivateKey.fromHex("BCF69F7AFF3273B864F9DD76896FACE8E3D3CF69A133585C8177816F14FC9B55")
        val publicKey2 = privateKey2.publicKey()
        assertEquals(publicKey2.value, ByteVector("03D7E9DD0C618C65DC2E3972E2AA406CCD34E5E77895C96DC48AF0CB16A1D9B8CE"))

        val address = Base58Check.encode(Base58.Prefix.PubkeyAddress, Crypto.hash160(publicKey2.toUncompressedBin()))
        assertEquals(address, "19FgFQGZy47NcGTJ4hfNdGMwS8EATqoa1X")
    }

    @Test
    fun `compress and decompress public keys`() {
        val publicKey1 = PrivateKey.fromHex("18E14A7B6A307F426A94F8114701E7C8E774E7F9A47E2C2035DB29A206321725").publicKey()
        assertTrue(Crypto.isPubKeyCompressedOrUncompressed(publicKey1.value.toByteArray()))
        assertTrue(Crypto.isPubKeyCompressed(publicKey1.value.toByteArray()))
        assertFalse(Crypto.isPubKeyUncompressed(publicKey1.value.toByteArray()))

        val uncompressed1 = publicKey1.toUncompressedBin()
        assertTrue(Crypto.isPubKeyCompressedOrUncompressed(uncompressed1))
        assertFalse(Crypto.isPubKeyCompressed(uncompressed1))
        assertTrue(Crypto.isPubKeyUncompressed(uncompressed1))

        val compressed1 = PublicKey.compress(uncompressed1)
        assertContentEquals(compressed1, publicKey1.value.toByteArray())
        assertTrue(Crypto.isPubKeyCompressedOrUncompressed(compressed1))
        assertTrue(Crypto.isPubKeyCompressed(compressed1))
        assertFalse(Crypto.isPubKeyUncompressed(compressed1))

        val publicKey2 = PublicKey(compressed1)
        assertTrue(Crypto.isPubKeyCompressedOrUncompressed(publicKey2.value.toByteArray()))
        assertTrue(Crypto.isPubKeyCompressed(publicKey2.value.toByteArray()))
        assertFalse(Crypto.isPubKeyUncompressed(publicKey2.value.toByteArray()))
        assertEquals(publicKey1.value, publicKey2.value)

        assertFails { PublicKey(uncompressed1) }
        val publicKey3 = PublicKey.parse(uncompressed1)
        assertTrue(Crypto.isPubKeyCompressedOrUncompressed(publicKey3.value.toByteArray()))
        assertTrue(Crypto.isPubKeyCompressed(publicKey3.value.toByteArray()))
        assertFalse(Crypto.isPubKeyUncompressed(publicKey3.value.toByteArray()))
        assertEquals(publicKey1.value, publicKey3.value)
    }

    @Test
    fun `public key parsing refuses invalid lengths and prefixes`() {
        val compressed = PrivateKey.fromHex("18E14A7B6A307F426A94F8114701E7C8E774E7F9A47E2C2035DB29A206321725").publicKey().value.toByteArray()
        val uncompressed = PrivateKey.fromHex("18E14A7B6A307F426A94F8114701E7C8E774E7F9A47E2C2035DB29A206321725").publicKey().toUncompressedBin()
        listOf(ByteArray(0), ByteArray(10), compressed + 1, uncompressed + 1).forEach { input ->
            assertFails { PublicKey.parse(input) }
            assertFails { PublicKey.compress(input) }
        }
        listOf(compressed.copyOf().also { it[0] = 4 }, uncompressed.copyOf().also { it[0] = 5 }).forEach { input ->
            assertFails { PublicKey.parse(input) }
            assertFails { PublicKey.compress(input) }
        }
        assertContentEquals(compressed, PublicKey.compress(compressed))
        assertContentEquals(compressed, PublicKey.compress(uncompressed))
    }

    @Test
    fun `sign wipes its native private key copy on success and verification failure`() {
        val privateKey = PrivateKey.fromHex("BCF69F7AFF3273B864F9DD76896FACE8E3D3CF69A133585C8177816F14FC9B55")
        val data = Crypto.sha256("this is a test".encodeToByteArray())
        val valid = Crypto.sign(data, privateKey).toByteArray()
        for (corrupt in listOf(false, true)) {
            var copy: ByteArray? = null
            val result = runCatching {
                Crypto.sign(data, privateKey) { hash, key ->
                    copy = key
                    if (corrupt) valid.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() } else Secp256k1.sign(hash, key)
                }
            }
            assertEquals(corrupt, result.exceptionOrNull() is Crypto.SignatureVerificationException)
            assertTrue(copy!!.all { it == 0.toByte() }, "corrupt=$corrupt")
        }
    }

    @Test
    fun `sign refuses a corrupted compact signature before returning it`() {
        val privateKey = PrivateKey.fromBase58(
            "cRp4uUnreGMZN8vB7nQFX6XWMHU5Lc73HMAhmcDEwHfbgRS66Cqp",
            Base58.Prefix.SecretKeyTestnet
        ).first
        val data = Crypto.sha256("this is a test".encodeToByteArray())
        val corrupted = Crypto.sign(data, privateKey).toByteArray().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFailsWith<Crypto.SignatureVerificationException> {
            Crypto.sign(data, privateKey) { _, _ -> corrupted }
        }
    }

    @Test
    fun `strict DER validation rejects high-bit length bytes without crashing`() {
        val sig = ByteArray(73)
        sig[0] = 0x30
        sig[1] = 0x46
        sig[2] = 0x02
        sig[3] = 0x80.toByte()

        assertFalse(Crypto.isDERSignature(sig))
    }

    @Test
    fun `lax DER decoder handles BER long-form sequence lengths`() {
        val sig = ByteArray(71)
        sig[0] = 0x30
        sig[1] = 0x81.toByte()
        sig[2] = 0x44
        sig[3] = 0x02
        sig[4] = 0x20
        sig[37] = 0x02
        sig[38] = 0x20

        assertEquals(ByteVector64.Zeroes, Crypto.decodeSignatureLax(sig))
    }

    @Test
    fun `lax DER decoder rejects malformed long-form integer lengths without throwing`() {
        val sig = ByteArray(70)
        sig[0] = 0x30
        sig[1] = 0x44
        sig[2] = 0x02
        sig[3] = 0x81.toByte()
        sig[4] = 0x20

        assertEquals(ByteVector64.Zeroes, Crypto.decodeSignatureLax(sig))
    }


    /** Strict (BIP 66) DER encoding of (r, s), without sighash byte. */
    private fun der(r: ByteArray, s: ByteArray): ByteArray {
        fun int(x: ByteArray): ByteArray {
            val v = x.dropWhile { it == 0.toByte() }.toByteArray().let { if (it.isEmpty()) byteArrayOf(0) else it }
            val padded = if (v[0] < 0) byteArrayOf(0) + v else v
            return byteArrayOf(0x02, padded.size.toByte()) + padded
        }
        val body = int(r) + int(s)
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

    private val priv = PrivateKey.fromHex("0101010101010101010101010101010101010101010101010101010101010101")
    private val pub = priv.publicKey()

    // secp256k1 curve order.
    private val n = Hex.decode("fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141")
    private val nMinusOne = Hex.decode("fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364140")
    private val max = ByteArray(32) { 0xff.toByte() }
    private val one = byteArrayOf(0x01)

    private val overflowing = mapOf(
        "r = 2^256-1" to der(max, one),
        "r = n" to der(n, one),
        "s = 2^256-1" to der(one, max),
        "s = n" to der(one, n),
        "r = s = 2^256-1" to der(max, max),
    )

    @Test
    fun `overflowing signatures are strictly DER-encoded and low-S`() {
        // This is what makes the issue reachable: the encoding checks accept these signatures.
        overflowing.forEach { (name, sig) ->
            assertTrue(Crypto.isDERSignature(sig + SigHash.SIGHASH_ALL.toByte()), name)
            assertTrue(Crypto.checkSignatureEncoding(sig + SigHash.SIGHASH_ALL.toByte(), ScriptFlags.STANDARD_SCRIPT_VERIFY_FLAGS), name)
        }
    }

    @Test
    fun `decodeSignatureLax returns an invalid signature for overflowing scalars`() {
        overflowing.forEach { (name, sig) -> assertEquals(ByteVector64.Zeroes, Crypto.decodeSignatureLax(sig), name) }
        // Boundary: n - 1 is a valid scalar and must be kept as is.
        assertEquals(ByteVector64(nMinusOne + ByteArray(31) + one), Crypto.decodeSignatureLax(der(nMinusOne, one)))
        assertEquals(ByteVector64(ByteArray(31) + one + nMinusOne), Crypto.decodeSignatureLax(der(one, nMinusOne)))
    }

    private data class Spend(val name: String, val scriptPubKey: ByteVector, val scriptSig: ByteVector, val witness: ScriptWitness)

    /** Scripts that succeed iff the signature check *fails* (without NULLFAIL). */
    private fun spends(sig: ByteArray): List<Spend> {
        val sigWithHashType = sig + SigHash.SIGHASH_ALL.toByte()
        val checkSigNot = listOf(OP_PUSHDATA(pub), OP_CHECKSIG, OP_NOT)
        val checkMultiSigNot = listOf(OP_1, OP_PUSHDATA(pub), OP_1, OP_CHECKMULTISIG, OP_NOT)
        return listOf(
            Spend("legacy checksig", Script.write(checkSigNot).byteVector(), Script.write(listOf(OP_PUSHDATA(sigWithHashType))).byteVector(), ScriptWitness.empty),
            Spend("legacy checkmultisig", Script.write(checkMultiSigNot).byteVector(), Script.write(listOf(OP_0, OP_PUSHDATA(sigWithHashType))).byteVector(), ScriptWitness.empty),
            Spend("p2wsh checksig", Script.write(Script.pay2wsh(checkSigNot)).byteVector(), ByteVector.empty, ScriptWitness(listOf(sigWithHashType.byteVector(), Script.write(checkSigNot).byteVector()))),
            Spend("p2wsh checkmultisig", Script.write(Script.pay2wsh(checkMultiSigNot)).byteVector(), ByteVector.empty, ScriptWitness(listOf(ByteVector.empty, sigWithHashType.byteVector(), Script.write(checkMultiSigNot).byteVector()))),
        )
    }

    private fun verify(spend: Spend, flags: Int): Result<Boolean> {
        val prevTx = Transaction(2, listOf(TxIn(OutPoint(TxId(ByteVector32.One), 0), ByteVector.empty, 0)), listOf(TxOut(100_000.sat(), spend.scriptPubKey)), 0)
        val tx = Transaction(2, listOf(TxIn(OutPoint(prevTx, 0), spend.scriptSig, 0, spend.witness)), listOf(TxOut(90_000.sat(), Script.write(Script.pay2wpkh(pub)).byteVector())), 0)
        val runner = ScriptTest.Runner(ScriptTest.Context(tx, 0, prevTx.txOut[0].amount, SpentOutputs(prevTx.txOut)), flags)
        return runCatching { runner.verifyScripts(spend.scriptSig, spend.scriptPubKey, spend.witness) }
    }

    // Consensus flags, plus the encoding checks that the overflowing signatures satisfy, but without NULLFAIL.
    private val flagsWithoutNullFail = ScriptFlags.MANDATORY_SCRIPT_VERIFY_FLAGS or ScriptFlags.SCRIPT_VERIFY_LOW_S or ScriptFlags.SCRIPT_VERIFY_STRICTENC

    @Test
    fun `overflowing signature makes signature checks fail without error`() {
        overflowing.forEach { (name, sig) ->
            spends(sig).forEach { spend ->
                val result = verify(spend, flagsWithoutNullFail)
                result.exceptionOrNull()?.let { fail("$name / ${spend.name}: unexpected ${it::class.simpleName}: ${it.message}") }
                assertTrue(result.getOrThrow(), "$name / ${spend.name}")
            }
        }
    }

    @Test
    fun `overflowing signature is rejected by NULLFAIL with a script error`() {
        overflowing.forEach { (name, sig) ->
            spends(sig).forEach { spend ->
                val result = verify(spend, flagsWithoutNullFail or ScriptFlags.SCRIPT_VERIFY_NULLFAIL)
                assertFalse(result.exceptionOrNull() is Secp256k1Exception, "$name / ${spend.name}: ${result.exceptionOrNull()}")
                assertFalse(result.getOrDefault(false), "$name / ${spend.name}")
            }
        }
    }

    @Test
    fun `in-range invalid signature behaves the same way`() {
        // Control case: (n - 1, 1) is a valid pair of scalars that doesn't verify. This already works and gives the
        // behaviour expected for overflowing signatures.
        spends(der(nMinusOne, one)).forEach { spend ->
            assertTrue(verify(spend, flagsWithoutNullFail).getOrThrow(), spend.name)
            assertFalse(verify(spend, flagsWithoutNullFail or ScriptFlags.SCRIPT_VERIFY_NULLFAIL).getOrDefault(false), spend.name)
        }
    }

}
