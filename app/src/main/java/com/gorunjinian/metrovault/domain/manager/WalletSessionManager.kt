package com.gorunjinian.metrovault.domain.manager

import com.gorunjinian.metrovault.core.storage.SecureStorage

/**
 * Manages wallet session lifecycle.
 * Handles login/logout, decoy mode, and session cleanup.
 * 
 * Extracted from Wallet.kt to follow single responsibility principle.
 */
class WalletSessionManager(
    private val secureStorage: SecureStorage,
    private val passphraseManager: PassphraseManager
) {

    var isDecoyMode: Boolean = false
        private set

    /**
     * Sets the session after successful login.
     *
     * @param isDecoy Whether this is a decoy vault session
     */
    fun setSession(isDecoy: Boolean) {
        this.isDecoyMode = isDecoy
    }

    /**
     * Clears the current session and all sensitive data.
     * 
     * @param onUnloadWallets Callback to unload all wallet states from memory
     */
    fun clearSession(onUnloadWallets: () -> Unit) {
        isDecoyMode = false
        passphraseManager.clearAll()
        secureStorage.clearSession()
        onUnloadWallets()
    }

    /**
     * Emergency wipe - clears all sensitive data immediately.
     * Use when emergency situations require immediate data destruction.
     * 
     * @param onClearSession Callback to clear the full session
     */
    fun emergencyWipe(onClearSession: () -> Unit) {
        passphraseManager.clearAll()
        onClearSession()
    }
}
