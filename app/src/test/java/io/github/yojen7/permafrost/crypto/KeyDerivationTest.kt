package io.github.yojen7.permafrost.crypto

import io.github.yojen7.permafrost.core.crypto.pbkdf2Hmac
import io.github.yojen7.permafrost.core.storage.KeyDerivation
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
 * Pins the key-derivation algorithms to their historical behavior: PBKDF2 and HMAC-SHA256, and
 * AES-GCM's refusals. VaultCryptoTest pins HKDF with the vault's own labels.
 *
 * CRITICAL: vaults are sealed with keys produced by these algorithms: if these vectors ever fail,
 * vaults on updated devices would become undecryptable. Do NOT update the vectors to make a
 * failing test pass; fix the implementation instead.
 */
class KeyDerivationTest {

    private fun hex(s: String): ByteArray =
        s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val ikm = ByteArray(32) { it.toByte() }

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

    /** A made-up password of up to 150 printable ASCII characters. */
    private fun randomPassword(random: Random) =
        String(CharArray(1 + random.nextInt(150)) { ' ' + random.nextInt(95) })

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
    fun `pbkdf2 matches platform at the 63, 64 and 65 byte HMAC block boundary`() {
        val salt = ByteArray(32) { (it + 1).toByte() }
        for (size in 63..65) {
            val password = "a".repeat(size)
            assertArrayEquals(
                "$size",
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
    fun `only printable ASCII passes, and pbkdf2 refuses anything else`() {
        for (good in listOf("", " ", "~", (' '..'~').joinToString(""))) {
            assertTrue(good, KeyDerivation.printable(good) && KeyDerivation.printable(good.toCharArray()))
        }
        val password = "test-main-pass-1"
        // A trailing NUL is the same as HMAC's own padding, and the low byte of U+0141 is an A's
        for (bad in listOf("$password\u0000", "\u0000$password", "test-\u0000pass", "$password\u001f", "$password\u007f",
            "p\u00e4ssword", "\u0141", "a\uD83Db", "\uD83D\uDD11")) {
            assertFalse(bad, KeyDerivation.printable(bad) || KeyDerivation.printable(bad.toCharArray()))
            assertThrows(bad, IllegalArgumentException::class.java) { KeyDerivation.pbkdf2(bad.toCharArray(), ByteArray(16), 2) }
        }
    }

    // ==================== AES-GCM ====================

    private val aad = byteArrayOf(1, 2, 3)

    @Test(expected = AEADBadTagException::class)
    fun `aes gcm rejects changed additional data`() {
        val key = ikm
        val encrypted = KeyDerivation.encryptAesGcm(byteArrayOf(42), key, aad)
        KeyDerivation.decryptAesGcm(encrypted, key, byteArrayOf(1, 2, 4))
    }

    @Test
    fun `aes gcm rejects truncated ciphertext`() {
        val result = runCatching {
            KeyDerivation.decryptAesGcm(ByteArray(KeyDerivation.GCM_IV_SIZE), ByteArray(32), aad)
        }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }
}
