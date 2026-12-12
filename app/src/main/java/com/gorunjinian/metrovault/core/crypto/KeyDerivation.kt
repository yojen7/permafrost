package com.gorunjinian.metrovault.core.crypto

import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure key-derivation and symmetric-encryption primitives shared by
 * [SessionKeyManager] and password verification/change in SecureStorage.
 *
 * Key hierarchy:
 * ```
 * password ──PBKDF2──▶ masterKey (never stored)
 *                        ├─HKDF("password-verification")─▶ verifier   (stored on disk)
 *                        └─HKDF("wallet-encryption")─────▶ encryption key (RAM only)
 * ```
 * The verifier and the encryption key are domain-separated: knowledge of the
 * stored verifier does not reveal the encryption key (HKDF is one-way).
 *
 * COMPATIBILITY: [hkdfSha256] and [encryptAesGcm]/[decryptAesGcm] must remain
 * byte-identical to the historical SessionKeyManager implementation — existing
 * wallets are encrypted with keys/ciphertexts produced by exactly these
 * algorithms. See KeyDerivationTest for the pinned reference vectors.
 */
object KeyDerivation {

    private const val KEY_SIZE_BITS = 256
    const val GCM_IV_SIZE = 12
    private const val GCM_TAG_BITS = 128

    private val INFO_WALLET_ENCRYPTION = "wallet-encryption".toByteArray()
    private val INFO_PASSWORD_VERIFICATION = "password-verification".toByteArray()

    /**
     * PBKDF2-HMAC-SHA256 key derivation (256-bit output).
     * The iteration count MUST come from the stored password record when
     * verifying, so records created with older counts keep working.
     */
    fun pbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_SIZE_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    /** Wallet-data encryption key. RAM only — must never be persisted. */
    fun deriveWalletEncryptionKey(masterKey: ByteArray): ByteArray =
        hkdfSha256(masterKey, INFO_WALLET_ENCRYPTION)

    /** Password verifier — safe to store on disk (one-way w.r.t. masterKey). */
    fun deriveVerifier(masterKey: ByteArray): ByteArray =
        hkdfSha256(masterKey, INFO_PASSWORD_VERIFICATION)

    /**
     * Simplified single-block HKDF-SHA256 (zero-salt extract, one expand round).
     * Byte-identical to the historical SessionKeyManager.hkdfDerive().
     */
    fun hkdfSha256(inputKey: ByteArray, info: ByteArray): ByteArray {
        val salt = ByteArray(32) // Zero salt (acceptable: input is already strong)
        val prk = hmacSha256(salt, inputKey)
        val okm = hmacSha256(prk, info + byteArrayOf(0x01))
        prk.fill(0)
        return okm
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /**
     * AES-256-GCM encryption. Output layout: IV (12 bytes) + ciphertext + tag.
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
