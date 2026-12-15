package com.gorunjinian.metrovault.core.crypto

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure key-derivation and symmetric-encryption primitives under the vault
 * (core/storage/Vault.kt): PBKDF2 for the app password (and BIP-39's seed), HKDF for the slot key
 * and the check tag, AES-256-GCM for the slots.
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

    /**
     * PBKDF2 (RFC 8018) with HMAC over [digest] ("SHA-256" or "SHA-512"), giving one block: as many
     * bytes as the digest (32 or 64), which is all the vault and BIP-39 take.
     *
     * The app's own, and not the platform's SecretKeyFactory: the platform's keeps copies of the
     * password and salt (its key object, its working buffers) that the caller can't reach, and
     * BIP-39's salt holds the passphrase. Here every array is this function's own and is zeroed
     * before it returns, and the digest is reset; [password] and [salt] are only read. The
     * caller zeroes the result.
     */
    fun pbkdf2Hmac(digest: String, password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        require(iterations > 0) { "iterations must be positive" }
        val md = MessageDigest.getInstance(digest)
        val h = md.digestLength
        // HMAC's block: 64 bytes for SHA-256, 128 for SHA-512
        val block = if (h > 32) 128 else 64
        val key = ByteArray(block)
        val inner = ByteArray(block)
        val outer = ByteArray(block)
        val u = ByteArray(h)
        val t = ByteArray(h)
        try {
            if (password.size > block) {
                md.update(password)
                md.digest(key, 0, h)
            } else {
                password.copyInto(key)
            }
            for (i in 0 until block) {
                inner[i] = (key[i].toInt() xor 0x36).toByte()
                outer[i] = (key[i].toInt() xor 0x5c).toByte()
            }
            // U1 = HMAC(salt || INT(1)), then U(i) = HMAC(U(i-1)); the output is their XOR
            md.update(inner)
            md.update(salt)
            md.update(FIRST_BLOCK)
            md.digest(u, 0, h)
            md.update(outer)
            md.update(u)
            md.digest(u, 0, h)
            u.copyInto(t)
            for (round in 1 until iterations) {
                md.update(inner)
                md.update(u)
                md.digest(u, 0, h)
                md.update(outer)
                md.update(u)
                md.digest(u, 0, h)
                for (i in 0 until h) t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
            }
            return t
        } catch (e: Throwable) {
            t.fill(0)
            throw e
        } finally {
            key.fill(0)
            inner.fill(0)
            outer.fill(0)
            u.fill(0)
            md.reset()
        }
    }

    private val FIRST_BLOCK = byteArrayOf(0, 0, 0, 1)

    /**
     * HMAC-SHA512 of [data] under [key], in a new array the caller zeroes; as [pbkdf2Hmac], every
     * other array is this function's own and zeroed, and [key] and [data] are only read. For
     * BIP-32's master key, whose input is the BIP-39 seed.
     */
    fun hmacSha512(key: ByteArray, data: ByteArray): ByteArray = hmac("SHA-512", key, data)

    /** HMAC-SHA256 over [MessageDigest]: avoids `Mac`/`SecretKeySpec` cloning key material (HKDF `prk`). */
    internal fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray = hmac("SHA-256", key, data)

    private fun hmac(digest: String, key: ByteArray, data: ByteArray): ByteArray {
        val md = MessageDigest.getInstance(digest)
        val h = md.digestLength
        val block = if (h > 32) 128 else 64
        val k = ByteArray(block)
        val pad = ByteArray(block)
        val inner = ByteArray(h)
        val out = ByteArray(h)
        try {
            if (key.size > block) {
                md.update(key)
                md.digest(k, 0, h)
            } else {
                key.copyInto(k)
            }
            for (i in 0 until block) pad[i] = (k[i].toInt() xor 0x36).toByte()
            md.update(pad)
            md.update(data)
            md.digest(inner, 0, h)
            for (i in 0 until block) pad[i] = (k[i].toInt() xor 0x5c).toByte()
            md.update(pad)
            md.update(inner)
            md.digest(out, 0, h)
            return out
        } catch (e: Throwable) {
            out.fill(0)
            throw e
        } finally {
            k.fill(0)
            pad.fill(0)
            inner.fill(0)
            md.reset()
        }
    }

    /**
     * Whether [chars] is valid UTF-16 (contains no unpaired surrogate) and can be encoded by [utf8].
     * Screens check this before touching the vault; [utf8] keeps throwing as a backstop.
     */
    fun isEncodable(chars: CharArray): Boolean {
        var i = 0
        while (i < chars.size) {
            val c = chars[i]
            if (c.isSurrogate()) {
                if (!c.isHighSurrogate() || i + 1 >= chars.size || !chars[i + 1].isLowSurrogate()) return false
                i++
            }
            i++
        }
        return true
    }

    /** Whether [chars] is valid UTF-16 (contains no unpaired surrogate) and can be encoded by [utf8]. */
    fun isEncodable(chars: CharSequence): Boolean {
        var i = 0
        while (i < chars.length) {
            val c = chars[i]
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
     * AES-256-GCM encryption. Output layout: IV (12 bytes) + ciphertext + tag.
     * Note: JCA's Cipher requires a SecretKeySpec, which clones [key] into an unreachable array.
     */
    fun encryptAesGcm(plaintext: ByteArray, key: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.iv + cipher.doFinal(plaintext)
    }

    /**
     * AES-256-GCM decryption of [encryptAesGcm] output.
     * @throws javax.crypto.AEADBadTagException on wrong key or tampered data
     */
    fun decryptAesGcm(encrypted: ByteArray, key: ByteArray): ByteArray = decryptAesGcm(encrypted, key, null)

    /**
     * AES-256-GCM encryption with additional authenticated data [aad], which the tag covers but the
     * output does not carry. Output layout as [encryptAesGcm]: IV (12 bytes) + ciphertext + tag.
     */
    fun encryptAesGcm(plaintext: ByteArray, key: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        cipher.updateAAD(aad)
        return cipher.iv + cipher.doFinal(plaintext)
    }

    /**
     * AES-256-GCM decryption of [encryptAesGcm] output made with the same [aad] (none when null).
     * @throws javax.crypto.AEADBadTagException on a wrong key, other AAD or tampered data
     */
    fun decryptAesGcm(encrypted: ByteArray, key: ByteArray, aad: ByteArray?): ByteArray {
        require(encrypted.size > GCM_IV_SIZE) { "Ciphertext too short" }
        val iv = encrypted.copyOfRange(0, GCM_IV_SIZE)
        val ciphertext = encrypted.copyOfRange(GCM_IV_SIZE, encrypted.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null) cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }
}
