package io.github.yojen7.permafrost.core.storage

import io.github.yojen7.permafrost.signer.internal.pbkdf2Hmac
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure key-derivation and symmetric-encryption primitives under the vault
 * (core/storage/Vault.kt): PBKDF2 for the app password (the loop is the signing core's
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
     * PBKDF2-HMAC-SHA256 key derivation (256-bit output) of [password] as UTF-8, the platform's
     * PBKDF2WithHmacSHA256 exactly. The iteration count comes from the vault file's header.
     * [password] is only read; its UTF-8 copy is zeroed here.
     */
    fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val bytes = utf8(password)
        return try {
            pbkdf2Hmac("SHA-256", bytes, salt, iterations)
        } finally {
            bytes.fill(0)
        }
    }

    /** HMAC-SHA256 over `MessageDigest`: avoids `Mac`/`SecretKeySpec` cloning key material (HKDF `prk`). */
    internal fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray = io.github.yojen7.permafrost.btc.crypto.hmac("SHA-256", key, data, 64)

    /**
     * Valid UTF-16 without NUL. A trailing zero byte can be indistinguishable from HMAC padding.
     */
    fun isEncodable(chars: CharArray): Boolean = isEncodable(java.nio.CharBuffer.wrap(chars))

    /** The same password rule for text still in a field. */
    fun isEncodable(chars: CharSequence): Boolean {
        var i = 0
        while (i < chars.length) {
            val c = chars[i]
            if (c == '\u0000') return false
            if (c.isSurrogate()) {
                if (!c.isHighSurrogate() || i + 1 >= chars.length || !chars[i + 1].isLowSurrogate()) return false
                i++
            }
            i++
        }
        return true
    }

    /**
     * [chars] as UTF-8, in a new array the caller zeroes; no String is made. Refuses malformed
     * UTF-16 (an unpaired surrogate) with [IllegalArgumentException] rather than replacing it with
     * '?', so two distinct inputs cannot collide onto the same derived key.
     */
    internal fun utf8(chars: CharArray): ByteArray {
        fun pair(i: Int) = chars[i].isHighSurrogate() && i + 1 < chars.size && chars[i + 1].isLowSurrogate()
        var size = 0
        var i = 0
        while (i < chars.size) {
            val c = chars[i].code
            size += when {
                c < 0x80 -> 1
                c < 0x800 -> 2
                pair(i) -> { i++; 4 }
                chars[i].isSurrogate() -> throw IllegalArgumentException("Malformed UTF-16: unpaired surrogate")
                else -> 3
            }
            i++
        }
        val out = ByteArray(size)
        var o = 0
        i = 0
        while (i < chars.size) {
            val c = chars[i].code
            when {
                c < 0x80 -> out[o++] = c.toByte()
                c < 0x800 -> {
                    out[o++] = (0xC0 or (c shr 6)).toByte()
                    out[o++] = (0x80 or (c and 0x3F)).toByte()
                }
                pair(i) -> {
                    val p = Character.toCodePoint(chars[i], chars[i + 1])
                    out[o++] = (0xF0 or (p shr 18)).toByte()
                    out[o++] = (0x80 or ((p shr 12) and 0x3F)).toByte()
                    out[o++] = (0x80 or ((p shr 6) and 0x3F)).toByte()
                    out[o++] = (0x80 or (p and 0x3F)).toByte()
                    i++
                }
                else -> {
                    out[o++] = (0xE0 or (c shr 12)).toByte()
                    out[o++] = (0x80 or ((c shr 6) and 0x3F)).toByte()
                    out[o++] = (0x80 or (c and 0x3F)).toByte()
                }
            }
            i++
        }
        return out
    }

    /**
     * Simplified single-block HKDF-SHA256 (zero-salt extract, one expand round).
     * Byte-identical to MetroVault's historical SessionKeyManager.hkdfDerive().
     */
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
