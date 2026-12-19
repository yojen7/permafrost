package io.github.yojen7.permafrost.crypto

import io.github.yojen7.permafrost.signer.internal.pbkdf2Hmac
import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import javax.crypto.AEADBadTagException
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pins the key-derivation algorithms to their historical behavior.
 *
 * CRITICAL: the HKDF vectors below were computed with an independent
 * implementation of the algorithm (HKDF-SHA256, 32-byte zero salt extract,
 * single expand round with info || 0x01), with the info strings MetroVault's
 * session keys used. Vaults are sealed with keys produced by this algorithm
 * (VaultCryptoTest pins the vault's own labels): if these vectors ever fail,
 * vaults on updated devices would become undecryptable. Do NOT update the
 * vectors to make a failing test pass; fix the implementation instead.
 */
class KeyDerivationTest {

    private fun hex(s: String): ByteArray =
        s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val ikm = ByteArray(32) { it.toByte() }

    private fun walletEncryption(key: ByteArray) = KeyDerivation.hkdfSha256(key, "wallet-encryption".toByteArray())
    private fun passwordVerification(key: ByteArray) = KeyDerivation.hkdfSha256(key, "password-verification".toByteArray())

    // ==================== HKDF pinned vectors ====================

    @Test
    fun `hkdf with the wallet-encryption label matches pinned vector`() {
        assertArrayEquals(
            hex("7ffa201434de84d82d3bfd200e5f27c60c6b276464a603e6b8a892144ddefab8"),
            walletEncryption(ikm)
        )
    }

    @Test
    fun `hkdf with the password-verification label matches pinned vector`() {
        assertArrayEquals(
            hex("a4b126551c4cb56c67dc6f3108bb372d695e1001c01dec1ff99c66d793ed61b3"),
            passwordVerification(ikm)
        )
    }

    @Test
    fun `hkdf depends on input key material`() {
        assertArrayEquals(
            hex("b9496a95e7c010cb126f80c95d1df9af0966f3797ff4023d8d14c498fde6f008"),
            walletEncryption(ByteArray(32) { 0xAA.toByte() })
        )
    }

    @Test
    fun `hkdf labels are domain separated`() {
        val verifier = passwordVerification(ikm)
        val encKey = walletEncryption(ikm)
        assertFalse(verifier.contentEquals(encKey))
    }

    // ==================== PBKDF2 ====================

    @Test
    fun `pbkdf2 is deterministic and iteration-sensitive`() {
        val salt = ByteArray(32) { 7 }
        val a = KeyDerivation.pbkdf2("correct horse".toCharArray(), salt, 1000)
        val b = KeyDerivation.pbkdf2("correct horse".toCharArray(), salt, 1000)
        val c = KeyDerivation.pbkdf2("correct horse".toCharArray(), salt, 2000)
        val d = KeyDerivation.pbkdf2("correct horsf".toCharArray(), salt, 1000)
        assertEquals(32, a.size)
        assertArrayEquals(a, b)
        assertFalse(a.contentEquals(c))
        assertFalse(a.contentEquals(d))
    }

    /**
     * PBKDF2 is the app's own (over MessageDigest), so that it keeps no copy of the password. Pinned
     * here with vectors computed by an independent implementation (Python's hashlib.pbkdf2_hmac),
     * and below against the platform's PBKDF2WithHmacSHA256, which the vault used before: a vault
     * made with either opens with the other. Do NOT update the vectors to make a failing test pass.
     */
    @Test
    fun `pbkdf2 matches pinned vectors`() {
        assertArrayEquals(
            hex("9b7d9ed9031c046cb40a700a730802a163ac2be28d80acccdbaeba7101198b03"),
            KeyDerivation.pbkdf2("correct horse".toCharArray(), ByteArray(32) { 7 }, 1000)
        )
        // Outside ASCII, a character outside the BMP included: hashed as UTF-8
        assertArrayEquals(
            hex("e44b4e0a56641c7f1c491c090c36ae4ed02b3e566298cb7f4c042a3401eecd60"),
            KeyDerivation.pbkdf2("p\u00e4ssw\u00f6rd-\u20ac-\uD83D\uDD11".toCharArray(), ByteArray(32) { it.toByte() }, 1000)
        )
        // A password longer than the HMAC block is hashed first
        assertArrayEquals(
            hex("d43a18cd77bafc1a4b0c6025dbbf29c7e6d67acce6ad02a736d4a3003b6a3c26"),
            KeyDerivation.pbkdf2("x".repeat(100).toCharArray(), "salt".toByteArray(), 2)
        )
        // The vault's own iteration count
        assertArrayEquals(
            hex("fe5e8e753c29d0b62a248dd2b7912464f10417bd0c6df8cb2b949e9f29a82ebc"),
            KeyDerivation.pbkdf2("test-main-pass-1".toCharArray(), ByteArray(32) { 0x5a }, 600_000)
        )
        assertArrayEquals(
            hex("145d44d70c92c370477ac580f4d94ff8fd651ea2c0151a4d3de324786591309f" +
                "3237482796515baf755f291771bcaa27bbbd0d68482caa5dadf2e8a22fe805ee"),
            pbkdf2Hmac("SHA-512", "x".repeat(200).toByteArray(), "mnemonicTREZOR".toByteArray(), 2048)
        )
    }

    private fun platformPbkdf2(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded.also { spec.clearPassword() }
    }

    /** A made-up password: ASCII, Latin-1, the BMP and supplementary 4-byte UTF-8 pairs, up to 150 characters. */
    private fun randomPassword(random: Random): String {
        val pools = listOf(('!'..'~').toList(), listOf('\u00e4', '\u00df', '\u00f8', '\u20ac', '\u4e2d', '\u0416'))
        val supplementary = listOf("\uD83D\uDD11", "\uD800\uDC00", "\uD83D\uDE00", "\uDBFF\uDFFF")
        return buildString {
            repeat(1 + random.nextInt(150)) {
                when (random.nextInt(10)) {
                    0 -> append(supplementary[random.nextInt(supplementary.size)])
                    in 1..2 -> append(pools[1][random.nextInt(pools[1].size)])
                    else -> append(pools[0][random.nextInt(pools[0].size)])
                }
            }
        }
    }

    @Test
    fun `pbkdf2 equals the platform's PBKDF2WithHmacSHA256`() {
        val random = Random(20261214)
        repeat(200) { i ->
            val password = randomPassword(random)
            val salt = ByteArray(random.nextInt(64) + 1).also(random::nextBytes)
            val iterations = 1 + random.nextInt(50)
            assertArrayEquals("case $i", platformPbkdf2(password.toCharArray(), salt, iterations), KeyDerivation.pbkdf2(password.toCharArray(), salt, iterations))
        }
        val salt = ByteArray(32).also(random::nextBytes)
        assertArrayEquals(platformPbkdf2("test-main-pass-1".toCharArray(), salt, 600_000), KeyDerivation.pbkdf2("test-main-pass-1".toCharArray(), salt, 600_000))
    }

    @Test
    fun `pbkdf2Hmac SHA-512 gives the BIP-39 seeds of the published vectors`() {
        for (v in Bip39Vectors.english) {
            assertArrayEquals(
                v.mnemonic, v.seed,
                pbkdf2Hmac("SHA-512", v.mnemonic.toByteArray(), ("mnemonic" + Bip39Vectors.PASSPHRASE).toByteArray(), 2048)
            )
        }
    }

    @Test
    fun `pbkdf2 reads the password and leaves it to the caller`() {
        val password = "a made-up password".toCharArray()
        KeyDerivation.pbkdf2(password, ByteArray(16), 10)
        assertArrayEquals("a made-up password".toCharArray(), password)
    }

    @Test
    fun `pbkdf2Hmac leaves its inputs as they were`() {
        val password = "a made-up password".toByteArray()
        val salt = ByteArray(16) { 3 }
        pbkdf2Hmac("SHA-256", password, salt, 10)
        assertArrayEquals("a made-up password".toByteArray(), password)
        assertArrayEquals(ByteArray(16) { 3 }, salt)
    }

    @Test
    fun `pbkdf2 matches platform at the 63, 64 and 65 UTF-8 byte HMAC block boundary`() {
        val salt = ByteArray(32) { (it + 1).toByte() }
        val cases = listOf(
            "63 ASCII" to "a".repeat(63),
            "64 ASCII" to "a".repeat(64),
            "65 ASCII" to "a".repeat(65),
            "63 UTF-8 with 2-byte char" to ("a".repeat(61) + "\u00e4"),
            "64 UTF-8 with 2-byte char straddling 64" to ("a".repeat(62) + "\u00e4"),
            "65 UTF-8 with 2-byte char straddling 64" to ("a".repeat(63) + "\u00e4"),
            "64 UTF-8 with 4-byte char" to ("a".repeat(60) + "\uD83D\uDD11"),
            "65 UTF-8 with 4-byte char straddling 64" to ("a".repeat(61) + "\uD83D\uDD11"),
        )
        for ((label, password) in cases) {
            val expectedBytes = password.toByteArray(Charsets.UTF_8).size
            assertTrue("$label ($expectedBytes bytes)", expectedBytes in 63..65)
            assertArrayEquals(
                label,
                platformPbkdf2(password.toCharArray(), salt, 5),
                KeyDerivation.pbkdf2(password.toCharArray(), salt, 5),
            )
        }
    }

    @Test
    fun `hmacSha256 matches JCA HmacSHA256 including 63, 64 and 65 byte keys`() {
        val random = Random(256)
        val keySizes = listOf(0, 1, 32, 63, 64, 65, 128) + List(100) { random.nextInt(200) }
        for (size in keySizes) {
            val key = ByteArray(size).also(random::nextBytes)
            val data = ByteArray(random.nextInt(200)).also(random::nextBytes)
            val mac = Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(if (key.isEmpty()) ByteArray(1) else key, "HmacSHA256"))
            }
            assertArrayEquals("keySize=$size", mac.doFinal(data), KeyDerivation.hmacSha256(key, data))
        }
    }

    @Test
    fun `password validation rejects NUL while raw PBKDF2 retains its specified padding`() {
        val password = "test-main-pass-1"
        val padded = password + '\u0000'
        val salt = ByteArray(16)
        assertArrayEquals(
            KeyDerivation.pbkdf2(password.toCharArray(), salt, 2),
            KeyDerivation.pbkdf2(padded.toCharArray(), salt, 2)
        )
        for (bad in listOf(padded, "\u0000$password", "test-\u0000pass")) {
            assertFalse(KeyDerivation.isEncodable(bad))
            assertFalse(KeyDerivation.isEncodable(bad.toCharArray()))
        }
    }

    @Test
    fun `utf8 and pbkdf2 refuse unpaired UTF-16 surrogates and accept valid 4-byte pairs`() {
        for (bad in listOf("a\uD83Db", "\uDD11x", "end\uD83D", "\uDD11\uD83D", "\uD83D\uD83D\uDD11")) {
            assertFalse("isEncodable(CharArray) refuses $bad", KeyDerivation.isEncodable(bad.toCharArray()))
            assertFalse("isEncodable(CharSequence) refuses $bad", KeyDerivation.isEncodable(bad))
            assertThrows(bad, IllegalArgumentException::class.java) { KeyDerivation.utf8(bad.toCharArray()) }
            assertThrows(bad, IllegalArgumentException::class.java) { KeyDerivation.pbkdf2(bad.toCharArray(), ByteArray(16), 2) }
        }
        for (good in listOf("", "plain", "\uD83D\uDD11", "\uD800\uDC00", "\uD83D\uDE00", "\uDBFF\uDFFF", "\u00e4\u20ac")) {
            assertTrue("isEncodable(CharArray) accepts $good", KeyDerivation.isEncodable(good.toCharArray()))
            assertTrue("isEncodable(CharSequence) accepts $good", KeyDerivation.isEncodable(good))
            assertArrayEquals(good, good.toByteArray(Charsets.UTF_8), KeyDerivation.utf8(good.toCharArray()))
        }
    }

    // ==================== AES-GCM ====================

    private val aad = byteArrayOf(1, 2, 3)

    @Test(expected = AEADBadTagException::class)
    fun `aes gcm rejects changed additional data`() {
        val key = walletEncryption(ikm)
        val encrypted = KeyDerivation.encryptAesGcm(byteArrayOf(42), key, aad)
        KeyDerivation.decryptAesGcm(encrypted, key, byteArrayOf(1, 2, 4))
    }

    @Test
    fun `aes gcm roundtrip and layout`() {
        val key = walletEncryption(ikm)
        val plaintext = "wallet key material".toByteArray()

        val encrypted = KeyDerivation.encryptAesGcm(plaintext, key, aad)
        // Layout: IV (12) + ciphertext (== plaintext length) + GCM tag (16)
        assertEquals(KeyDerivation.GCM_IV_SIZE + plaintext.size + 16, encrypted.size)

        assertArrayEquals(plaintext, KeyDerivation.decryptAesGcm(encrypted, key, aad))
    }

    @Test
    fun `aes gcm uses a fresh iv per encryption`() {
        val key = walletEncryption(ikm)
        val plaintext = "same plaintext".toByteArray()
        val a = KeyDerivation.encryptAesGcm(plaintext, key, aad)
        val b = KeyDerivation.encryptAesGcm(plaintext, key, aad)
        assertFalse(a.copyOfRange(0, 12).contentEquals(b.copyOfRange(0, 12)))
    }

    @Test(expected = AEADBadTagException::class)
    fun `aes gcm rejects wrong key`() {
        val encrypted = KeyDerivation.encryptAesGcm(
            "secret".toByteArray(),
            walletEncryption(ikm), aad
        )
        KeyDerivation.decryptAesGcm(encrypted, ByteArray(32) { 0x55 }, aad)
    }

    @Test
    fun `aes gcm rejects truncated ciphertext`() {
        val result = runCatching {
            KeyDerivation.decryptAesGcm(ByteArray(KeyDerivation.GCM_IV_SIZE), ByteArray(32), aad)
        }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }
}
