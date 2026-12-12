package com.gorunjinian.metrovault.core.storage

import com.gorunjinian.metrovault.core.crypto.KeyDerivation
import com.gorunjinian.metrovault.data.model.WalletKeys
import com.gorunjinian.metrovault.data.model.WalletMetadata
import org.json.JSONObject
import java.nio.ByteBuffer

/** A vault's contents: its one wallet's key material and metadata. */
data class StoredWallet(val keys: WalletKeys, val metadata: WalletMetadata)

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
    } catch (e: Exception) {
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

    /** The body of a vault: empty for a vault without a wallet, else its key and metadata as JSON. */
    fun body(wallet: StoredWallet?): ByteArray {
        if (wallet == null) return ByteArray(0)
        return JSONObject()
            .put("key", JSONObject(wallet.keys.toJson()))
            .put("meta", JSONObject(wallet.metadata.toJson()))
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    /**
     * The wallet in [body], or null for an empty vault and for a body that does not read (a record
     * this app no longer accepts). The session still counts the second as a wallet.
     */
    fun wallet(body: ByteArray): StoredWallet? {
        if (body.isEmpty()) return null
        return try {
            val obj = JSONObject(String(body, Charsets.UTF_8))
            StoredWallet(
                WalletKeys.fromJson(obj.getJSONObject("key").toString()),
                WalletMetadata.fromJson(obj.getJSONObject("meta").toString())
            )
        } catch (e: Exception) {
            null
        }
    }
}
