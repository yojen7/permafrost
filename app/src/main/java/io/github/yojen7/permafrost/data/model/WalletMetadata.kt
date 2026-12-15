package io.github.yojen7.permafrost.data.model

/**
 * Wallet metadata - non-sensitive data for display.
 * Stored as JSON in the vault, after the wallet's BIP-39 entropy, inside its slot sealed with
 * AES-256-GCM (core/storage/VaultCrypto.body). The metadata is the only text in the vault.
 * 
 * FIELD DEFINITIONS:
 * - hasPassphrase: Controls wallet unlock behavior
 *   - false: Opens directly: the seed is derived from the stored entropy alone
 *   - true: Passphrase entry required on open: the seed is derived from the stored entropy and
 *     the passphrase entered, and must give [masterFingerprint]
 */
data class WalletMetadata(
    val id: String,
    val name: String,
    val derivationPath: String,
    val masterFingerprint: String,
    val hasPassphrase: Boolean,  // true = passphrase entry required on open
    val createdAt: Long,
    val accounts: List<Int> = listOf(0),      // Account numbers under this wallet
    val activeAccountNumber: Int = 0,          // Currently active account number
    val keyIds: List<String> = emptyList()     // The key record's id in records before body v2; no longer written
) {

    /**
     * Get the derivation path for the active account.
     * If activeAccountNumber differs from the stored path's account, builds a new path.
     */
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
            // Serialize keyIds
            if (keyIds.isNotEmpty()) {
                put("keyIds", org.json.JSONArray(keyIds))
            }
        }.toString()
    }

    companion object {
        /**
         * Deserializes WalletMetadata from JSON. A record Permafrost never writes (multisig, a
         * path other than BIP-84, an older app's savePassphraseLocally) is refused.
         */
        fun fromJson(json: String): WalletMetadata {
            val obj = org.json.JSONObject(json)
            // Permafrost has no multisig wallets. A record of one is refused, never read as a
            // single-seed wallet; storage skips a record that fails to read
            require(!obj.optBoolean("isMultisig", false) && !obj.has("multisigConfig")) {
                "Permafrost has no multisig wallets"
            }
            // Permafrost has only BIP-84 accounts: a record with any other path (BIP-44, BIP-49,
            // BIP-86 and the like) is refused the same way, never read as a native segwit wallet
            DerivationPaths.getAccountNumber(obj.getString("derivationPath"))
            
            // An older app could save the passphrase, and read hasPassphrase through this field
            require(!obj.has("savePassphraseLocally")) { "A record of an older app" }
            val hasPassphrase = obj.optBoolean("hasPassphrase", false)
            
            // Absent accounts read as account 0
            val accounts = if (obj.has("accounts")) {
                val arr = obj.getJSONArray("accounts")
                (0 until arr.length()).map { arr.getInt(it) }
            } else {
                listOf(0)
            }
            val activeAccountNumber = obj.optInt("activeAccountNumber", 0)
            
            // Accounts have numbers only. A record that still holds "accountNames" (names were
            // stored until the Views port) reads without them, and loses them at its next write.

            // keyIds are written only when not empty
            val keyIds = if (obj.has("keyIds")) {
                val arr = obj.getJSONArray("keyIds")
                (0 until arr.length()).map { arr.getString(it) }
            } else {
                emptyList()
            }

            return WalletMetadata(
                id = obj.getString("id"),
                name = obj.getString("name"),
                derivationPath = obj.getString("derivationPath"),
                masterFingerprint = obj.optString("masterFingerprint", "").lowercase(),  // Normalize to lowercase
                hasPassphrase = hasPassphrase,
                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                accounts = accounts,
                activeAccountNumber = activeAccountNumber,
                keyIds = keyIds
            )
        }
    }
}

