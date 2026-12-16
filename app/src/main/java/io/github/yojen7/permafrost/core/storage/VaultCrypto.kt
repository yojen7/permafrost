package io.github.yojen7.permafrost.core.storage

import io.github.yojen7.permafrost.core.crypto.KeyDerivation
import io.github.yojen7.permafrost.data.model.WalletMetadata
import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException

/**
 * A wallet to store: its BIP-39 entropy (16 to 32 bytes) and its metadata. [entropy] is its maker's
 * array: the vault copies it into the body, and the maker zeroes it. A plain class, so that no
 * generated `copy` or `toString` reaches the entropy.
 */
class StoredWallet(val entropy: ByteArray, val metadata: WalletMetadata)

/** Which vault a slot holds. Inside the ciphertext only; nothing outside this package sees it. */
internal enum class Role(val code: Byte) {
    MAIN(1), DECOY(2), DURESS(3);

    companion object {
        fun of(code: Byte): Role? = entries.firstOrNull { it.code == code }
    }
}

/**
 * The derivations and the slot format below [Vault]:
 *
 * ```
 * stretched ──HKDF("permafrost/slot/v1")──▶ slot key    (seals the vault's slot)
 * pre       ──HKDF("permafrost/check/v1")─▶ check tag   (re-checks a typed password in a session)
 * ```
 */
internal object VaultCrypto {
    private val SLOT_INFO = "permafrost/slot/v1".toByteArray(Charsets.US_ASCII)
    private val CHECK_INFO = "permafrost/check/v1".toByteArray(Charsets.US_ASCII)

    /** The largest body a payload holds: the payload less its role and length. */
    const val MAX_BODY = VaultFile.PAYLOAD_SIZE - 3

    fun slotKey(stretched: ByteArray): ByteArray = KeyDerivation.hkdfSha256(stretched, SLOT_INFO)

    fun checkTag(pre: ByteArray): ByteArray = KeyDerivation.hkdfSha256(pre, CHECK_INFO)

    /** IV, ciphertext and tag of [payload], exactly [VaultFile.SLOT_SIZE] bytes. */
    fun seal(slotKey: ByteArray, aad: ByteArray, payload: ByteArray): ByteArray {
        require(payload.size == VaultFile.PAYLOAD_SIZE)
        return KeyDerivation.encryptAesGcm(payload, slotKey, aad)
    }

    /** The payload of [slot] under [slotKey], or null when the key, the AAD or the bytes don't match. */
    fun open(slotKey: ByteArray, aad: ByteArray, slot: ByteArray): ByteArray? = try {
        KeyDerivation.decryptAesGcm(slot, slotKey, aad)
    } catch (e: AEADBadTagException) {
        null
    }

    /** Role, body length, body and zero padding; null when [body] does not fit. */
    fun payload(role: Role, body: ByteArray): ByteArray? {
        if (body.size > MAX_BODY) return null
        return ByteBuffer.allocate(VaultFile.PAYLOAD_SIZE).apply {
            put(role.code)
            putShort(body.size.toShort())
            put(body)
        }.array()
    }

    /** The role and body of an opened payload, or null when it is not one this app writes. */
    fun parsePayload(payload: ByteArray): Pair<Role, ByteArray>? {
        if (payload.size != VaultFile.PAYLOAD_SIZE) return null
        val buf = ByteBuffer.wrap(payload)
        val role = Role.of(buf.get()) ?: return null
        val length = buf.getShort().toInt() and 0xFFFF
        if (length > MAX_BODY) return null
        return role to ByteArray(length).also { buf.get(it) }
    }

    /** The body's version (v1 was JSON text, which starts with '{'). */
    const val BODY_VERSION: Byte = 2

    /** The entropy sizes BIP-39 allows: 12 to 24 words. */
    internal fun isEntropySize(size: Int): Boolean = size in 16..32 step 4

    /**
     * The body of a vault: empty for a vault without a wallet, else
     * ```
     * version 0x02 (1) | entropy size n (1) | entropy (n) | metadata, UTF-8 JSON (to the end)
     * ```
     * The entropy is never part of any text: only the metadata, which is not secret, is JSON.
     */
    fun body(wallet: StoredWallet?): ByteArray {
        if (wallet == null) return ByteArray(0)
        val n = wallet.entropy.size
        require(isEntropySize(n)) { "invalid entropy size $n" }
        val meta = wallet.metadata.toJson().toByteArray(Charsets.UTF_8)
        return ByteArray(2 + n + meta.size).also { body ->
            body[0] = BODY_VERSION
            body[1] = n.toByte()
            wallet.entropy.copyInto(body, 2)
            meta.copyInto(body, 2 + n)
        }
    }

    /** The entropy size of a body this app reads, or null (empty, wrong version, bad size, or no metadata). */
    internal fun entropySize(body: ByteArray): Int? {
        if (body.size < 2 || body[0] != BODY_VERSION) return null
        val n = body[1].toInt()
        return n.takeIf { isEntropySize(it) && body.size > 2 + it }
    }

    /**
     * The wallet's metadata in [body], or null for an empty vault and for a body that does not read
     * (a record this app no longer accepts). The session still counts the second as a wallet. Only
     * the metadata's bytes are decoded as text.
     */
    fun metadata(body: ByteArray): WalletMetadata? {
        val n = entropySize(body) ?: return null
        return try {
            WalletMetadata.fromJson(String(body, 2 + n, body.size - 2 - n, Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    /** A copy of the wallet's entropy in [body], which the caller zeroes; null as for [metadata]. */
    fun entropy(body: ByteArray): ByteArray? {
        val n = entropySize(body) ?: return null
        if (metadata(body) == null) return null
        return body.copyOfRange(2, 2 + n)
    }
}
