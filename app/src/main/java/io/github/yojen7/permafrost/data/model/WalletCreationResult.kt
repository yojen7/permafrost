package io.github.yojen7.permafrost.data.model

sealed class WalletCreationResult {
    data class Success(val metadata: WalletMetadata) : WalletCreationResult()
    data class Error(val reason: WalletCreationError) : WalletCreationResult()
}

enum class WalletCreationError(val message: String) {
    NOT_AUTHENTICATED("Permafrost locked before the wallet was saved. Unlock it and import again."),
    INVALID_MNEMONIC("These words don't form a valid seed. Check each word."),
    WALLET_CREATION_FAILED("The wallet couldn't be made from these words. Check them and import again."),
    STORAGE_FAILED("The wallet couldn't be saved. Nothing was stored: import again."),
    VAULT_HAS_WALLET(
        "This vault already holds a wallet. Permafrost keeps one seed per vault: Delete All " +
            "Wallets, in Settings, Advanced, empties it."
    ),
    UNKNOWN_ERROR("The import didn't finish. Nothing was stored: import again.")
}
