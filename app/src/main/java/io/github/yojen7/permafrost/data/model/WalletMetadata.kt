package io.github.yojen7.permafrost.data.model

/**
 * Non-sensitive wallet data for display. Stored as JSON in the vault, after the wallet's BIP-39
 * entropy, inside its slot sealed with AES-256-GCM (core/storage/VaultCrypto.body). The metadata is
 * the only text in the vault.
 *
 * With [hasPassphrase], the seed is derived from the stored entropy and the passphrase entered on
 * open, and must give [masterFingerprint]; without, from the stored entropy alone.
 */
data class WalletMetadata(
    val id: String,
    val name: String,
    val derivationPath: String,
    val masterFingerprint: String,
    val hasPassphrase: Boolean,
    val createdAt: Long,
    val accounts: List<Int> = listOf(0),
    val activeAccountNumber: Int = 0,
) {

    /** The active account's path: built anew when its account differs from the stored path's. */
    fun getActiveDerivationPath(): String {
        val pathAccount = DerivationPaths.getAccountNumber(derivationPath)
        return if (pathAccount == activeAccountNumber) {
            derivationPath
        } else {
            DerivationPaths.withAccountNumber(derivationPath, activeAccountNumber)
        }
    }

    fun toJson(): String {
        return org.json.JSONObject().apply {
            put("id", id)
            put("name", name)
            put("derivationPath", derivationPath)
            put("masterFingerprint", masterFingerprint)
            put("hasPassphrase", hasPassphrase)
            put("createdAt", createdAt)
            put("accounts", org.json.JSONArray(accounts))
            put("activeAccountNumber", activeAccountNumber)
        }.toString()
    }

    companion object {
        /** Reads what [toJson] wrote. A record that lacks a field, or whose path isn't BIP-84, is refused. */
        fun fromJson(json: String): WalletMetadata {
            val obj = org.json.JSONObject(json)
            DerivationPaths.getAccountNumber(obj.getString("derivationPath"))
            val accounts = obj.getJSONArray("accounts")
            return WalletMetadata(
                id = obj.getString("id"),
                name = obj.getString("name"),
                derivationPath = obj.getString("derivationPath"),
                masterFingerprint = obj.getString("masterFingerprint").lowercase(),
                hasPassphrase = obj.getBoolean("hasPassphrase"),
                createdAt = obj.getLong("createdAt"),
                accounts = (0 until accounts.length()).map { accounts.getInt(it) },
                activeAccountNumber = obj.getInt("activeAccountNumber"),
            )
        }
    }
}

