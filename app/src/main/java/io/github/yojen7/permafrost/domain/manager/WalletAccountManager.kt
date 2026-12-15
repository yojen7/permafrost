package io.github.yojen7.permafrost.domain.manager

import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.data.repository.WalletListStore

/**
 * Manages wallet account operations.
 * Handles adding, removing and switching accounts within a wallet. An account is its number: it
 * has no name of its own.
 *
 * Extracted from Wallet.kt to follow single responsibility principle.
 */
class WalletAccountManager(
    private val sessions: Sessions,
    private val walletList: WalletListStore
) {

    /**
     * Add a new account number to a wallet.
     *
     * @return false if already exists or storage fails
     */
    suspend fun addAccount(
        walletId: String,
        accountNumber: Int
    ): Boolean = withContext(Dispatch.background) {
        val metadata = walletList.find(walletId) ?: return@withContext false

        if (metadata.accounts.contains(accountNumber)) return@withContext false

        val updated = metadata.copy(
            accounts = (metadata.accounts + accountNumber).sorted()
        )

        if (save(updated)) {
            walletList.replace(updated)
            true
        } else false
    }

    /**
     * Remove an account from a wallet.
     *
     * @return false if: doesn't exist, is currently active, is the last account, or storage fails
     */
    suspend fun removeAccount(
        walletId: String,
        accountNumber: Int
    ): Boolean = withContext(Dispatch.background) {
        val metadata = walletList.find(walletId) ?: return@withContext false

        // Validation checks
        if (!metadata.accounts.contains(accountNumber)) return@withContext false
        if (metadata.activeAccountNumber == accountNumber) return@withContext false
        if (metadata.accounts.size <= 1) return@withContext false

        val updated = metadata.copy(
            accounts = metadata.accounts.filter { it != accountNumber }
        )

        if (save(updated)) {
            walletList.replace(updated)
            true
        } else false
    }

    /**
     * Switch the active account for a wallet.
     * This will unload and reload the wallet with the new account's derivation path.
     *
     * @param onUnloadWallet Callback to unload wallet from memory
     * @param onOpenWallet Callback to reload wallet with new derivation path
     * @return true if switch succeeded
     */
    suspend fun switchAccount(
        walletId: String,
        accountNumber: Int,
        onUnloadWallet: (String) -> Unit,
        onOpenWallet: suspend (String) -> Boolean
    ): Boolean = withContext(Dispatch.background) {
        val metadata = walletList.find(walletId) ?: return@withContext false

        if (!metadata.accounts.contains(accountNumber)) return@withContext false
        if (metadata.activeAccountNumber == accountNumber) return@withContext true // Already active

        val updated = metadata.copy(activeAccountNumber = accountNumber)

        if (save(updated)) {
            walletList.replace(updated)
            // Reload wallet with new account path
            onUnloadWallet(walletId)
            val reloaded = onOpenWallet(walletId)
            reloaded
        } else false
    }

    /** Writes [updated] through the open session; false when there is none or the write fails. */
    private fun save(updated: WalletMetadata): Boolean = sessions.current()?.updateMetadata(updated) == true

    /**
     * Get active account number for a wallet.
     */
    fun getActiveAccountNumber(walletId: String?): Int {
        if (walletId == null) return 0
        return walletList.find(walletId)?.activeAccountNumber ?: 0
    }
}
