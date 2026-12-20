// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import io.github.yojen7.permafrost.vendortest.kotlintest.*

class CryptoTestsCommon {
    private fun PublicKey.toUncompressedBin(): ByteArray = Secp256k1.pubkeyParse(value.toByteArray())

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
    fun `sign wipes a compact signature whose wrapper cannot be built`() {
        val privateKey = PrivateKey.fromHex("BCF69F7AFF3273B864F9DD76896FACE8E3D3CF69A133585C8177816F14FC9B55")
        val data = Crypto.sha256("this is a test".encodeToByteArray())
        val malformed = ByteArray(63) { 7 }
        assertFailsWith<IllegalArgumentException> {
            Crypto.sign(data, privateKey) { _, _ -> malformed }
        }
        assertContentEquals(ByteArray(63), malformed)
    }

    @Test
    fun `verification wipes its compact copy when checking fails`() {
        val privateKey = PrivateKey.fromHex("BCF69F7AFF3273B864F9DD76896FACE8E3D3CF69A133585C8177816F14FC9B55")
        val data = Crypto.sha256("this is a test".encodeToByteArray())
        val signature = Crypto.sign(data, privateKey)
        val original = signature.toByteArray()
        for (throws in listOf(false, true)) {
            var compact: ByteArray? = null
            val verified = Crypto.verifySignature(data, signature, privateKey.publicKey()) { bytes, _, _ ->
                compact = bytes
                if (throws) throw IllegalStateException("verification failed") else false
            }
            assertFalse(verified)
            assertContentEquals(ByteArray(64), compact)
            assertContentEquals(original, signature.toByteArray())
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
}
