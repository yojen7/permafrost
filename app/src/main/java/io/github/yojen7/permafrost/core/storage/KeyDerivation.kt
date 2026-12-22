package io.github.yojen7.permafrost.core.storage

import io.github.yojen7.permafrost.core.crypto.pbkdf2Hmac
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure key-derivation and symmetric-encryption primitives under the vault
 * (core/storage/Vault.kt): PBKDF2 for the app password (the loop is
 * [pbkdf2Hmac], which BIP-39's seed also takes), the password rule, HKDF for the slot key and the
 * check tag, AES-256-GCM for the slots. Nothing here derives a wallet's seed or keys.
 *
 * COMPATIBILITY: [hkdfSha256] and [encryptAesGcm]/[decryptAesGcm] must stay
 * byte-identical: vault files are sealed with keys and ciphertexts produced by
 * exactly these algorithms. See KeyDerivationTest and VaultCryptoTest for the
 * pinned reference vectors.
 */
object KeyDerivation {

    const val GCM_IV_SIZE = 12
    private const val GCM_TAG_BITS = 128

    /**
     * PBKDF2-HMAC-SHA256 key derivation (256-bit output) of [password], the platform's
     * PBKDF2WithHmacSHA256 exactly. The iteration count comes from the vault file's header.
     * [password] is only read; its copy as bytes is zeroed here. It must be [printable], one byte a
     * character: any other is refused, so that two passwords never give the same bytes.
     */
    fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        require(printable(password)) { "Not a printable ASCII password" }
        val bytes = ByteArray(password.size) { password[it].code.toByte() }
        return try {
            pbkdf2Hmac("SHA-256", bytes, salt, iterations)
        } finally {
            bytes.fill(0)
        }
    }

    /** HMAC-SHA256 over `MessageDigest`: avoids `Mac`/`SecretKeySpec` cloning key material (HKDF `prk`). */
    internal fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray = io.github.yojen7.permafrost.btc.crypto.hmac("SHA-256", key, data, 64)

    /**
     * The one password rule, at setup, unlock and every check: printable ASCII. It has no NUL, which
     * as a trailing byte can be indistinguishable from HMAC padding.
     */
    fun printable(chars: CharSequence) = chars.all { it in ' '..'~' }

    fun printable(chars: CharArray) = printable(java.nio.CharBuffer.wrap(chars))

    /** Single-block HKDF-SHA256 (zero-salt extract, one expand round). */
    fun hkdfSha256(inputKey: ByteArray, info: ByteArray): ByteArray {
        val salt = ByteArray(32) // Zero salt (acceptable: input is already strong)
        val prk = hmacSha256(salt, inputKey)
        return try {
            hmacSha256(prk, info + byteArrayOf(0x01))
        } finally {
            prk.fill(0)
        }
    }

    /**
     * AES-256-GCM encryption with additional authenticated data [aad], which the tag covers but the
     * output does not carry. Output layout: IV (12 bytes) + ciphertext + tag.
     */
    fun encryptAesGcm(plaintext: ByteArray, key: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        cipher.updateAAD(aad)
        return cipher.iv + cipher.doFinal(plaintext)
    }

    /**
     * AES-256-GCM decryption of [encryptAesGcm] output made with the same [aad].
     * @throws javax.crypto.AEADBadTagException on a wrong key, other AAD or tampered data
     */
    fun decryptAesGcm(encrypted: ByteArray, key: ByteArray, aad: ByteArray): ByteArray {
        require(encrypted.size > GCM_IV_SIZE) { "Ciphertext too short" }
        val iv = encrypted.copyOfRange(0, GCM_IV_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(encrypted, GCM_IV_SIZE, encrypted.size - GCM_IV_SIZE)
    }
}
