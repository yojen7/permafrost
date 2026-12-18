package io.github.yojen7.permafrost.signer.internal

import java.security.MessageDigest

/**
 * PBKDF2 (RFC 8018) with HMAC over [digest] ("SHA-256" or "SHA-512"), giving one block: as many
 * bytes as the digest (32 or 64), which is all the vault and BIP-39 take.
 *
 * The app's own, and not the platform's SecretKeyFactory: the platform's keeps copies of the
 * password and salt (its key object, its working buffers) that the caller can't reach, and
 * BIP-39's salt holds the passphrase. Here every array is this function's own and is zeroed
 * before it returns, and the digest is reset; [password] and [salt] are only read. The
 * caller zeroes the result. The pads are built once here and reused for every round: a keyed
 * HMAC shared with BIP-32's is not less code, and one HMAC call per round rebuilds them.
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
