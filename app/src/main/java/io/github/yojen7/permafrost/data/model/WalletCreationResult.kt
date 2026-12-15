package io.github.yojen7.permafrost.data.model

/**
 * Result type for wallet creation operations.
 */
sealed class WalletCreationResult {
    data class Success(val metadata: WalletMetadata) : WalletCreationResult()
    data class Error(val reason: WalletCreationError) : WalletCreationResult()
}

/**
 * Enumeration of wallet creation error types with user-friendly messages.
 */
enum class WalletCreationError(val message: String) {
    NOT_AUTHENTICATED("Session not authenticated. Please unlock the app first."),
    INVALID_MNEMONIC("Invalid mnemonic phrase. Please check and try again."),
    WALLET_CREATION_FAILED("Failed to create wallet from mnemonic."),
    STORAGE_FAILED("Failed to save wallet to secure storage."),
    VAULT_HAS_WALLET(
        "This vault already holds a wallet. Permafrost keeps one seed per vault: Delete All " +
            "Wallets, in Settings, Advanced, empties it."
    ),
    UNKNOWN_ERROR("An unexpected error occurred.")
}
