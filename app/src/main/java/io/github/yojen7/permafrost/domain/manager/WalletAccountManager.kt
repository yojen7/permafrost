package io.github.yojen7.permafrost.domain.manager

import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.data.repository.WalletListStore

/** How an account switch ended. */
enum class AccountSwitch {
    SWITCHED,

    /** The account in use before is still the one in use. */
    UNCHANGED,

    /** The new account didn't load and the old one couldn't be put back: no wallet is open. */
    NOTHING_OPEN,
}

/**
 * Adds, removes and switches accounts within a wallet. An account is its number: it has no name of
 * its own.
 */
class WalletAccountManager(
    private val sessions: Sessions,
    private val walletList: WalletListStore
) {

    /** Adds an account number; false if it exists or storage fails. */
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

    /** Removes an account; false if it doesn't exist, is the active or the last one, or storage fails. */
    suspend fun removeAccount(
        walletId: String,
        accountNumber: Int
    ): Boolean = withContext(Dispatch.background) {
        val metadata = walletList.find(walletId) ?: return@withContext false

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
     * Switches the active account: unloads the wallet, then reopens it with the new account's path.
     * The open reads the account from the vault, so the vault is written first; if the new account
     * then doesn't load, the vault and the list go back to the old one and that is opened again.
     * When that fails too, nothing is open and the caller is told so.
     */
    suspend fun switchAccount(
        walletId: String,
        accountNumber: Int,
        onUnloadWallet: (String) -> Unit,
        onOpenWallet: suspend (String) -> Boolean
    ): AccountSwitch = withContext(Dispatch.background) {
        val metadata = walletList.find(walletId) ?: return@withContext AccountSwitch.UNCHANGED

        if (!metadata.accounts.contains(accountNumber)) return@withContext AccountSwitch.UNCHANGED
        if (metadata.activeAccountNumber == accountNumber) return@withContext AccountSwitch.SWITCHED

        val updated = metadata.copy(activeAccountNumber = accountNumber)

        if (!save(updated)) return@withContext AccountSwitch.UNCHANGED
        walletList.replace(updated)
        onUnloadWallet(walletId)
        if (onOpenWallet(walletId)) return@withContext AccountSwitch.SWITCHED

        if (!save(metadata)) return@withContext AccountSwitch.NOTHING_OPEN
        walletList.replace(metadata)
        if (onOpenWallet(walletId)) AccountSwitch.UNCHANGED else AccountSwitch.NOTHING_OPEN
    }

    /** Writes [updated] through the open session; false when there is none or the write fails. */
    private fun save(updated: WalletMetadata): Boolean = sessions.current()?.updateMetadata(updated) == true

    fun getActiveAccountNumber(walletId: String?): Int {
        if (walletId == null) return 0
        return walletList.find(walletId)?.activeAccountNumber ?: 0
    }
}
