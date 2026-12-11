package com.gorunjinian.metrovault.data.model

/** What a wallet derives. Every wallet is stored in the vault. */
enum class WalletKind { SINGLE_SIG, MULTISIG }

/** A wallet feature that only some wallets offer. [WalletProfile.supports] decides which. */
enum class WalletFeature {
    VIEW_ADDRESSES,
    SIGN_PSBT,
    CHECK_ADDRESS,
    EXPORT,
    SIGN_MESSAGE,
    DIFFERENT_ACCOUNTS,
    CHANGE_ADDRESS_TYPE,
    DELETE,
    COORDINATOR_EXPORT,
    ACCOUNT_KEYS_AND_DESCRIPTORS,
    SEED_PHRASE,
    PASSPHRASE,
}

/**
 * The one answer to "what can this wallet do?". Screens, shortcuts and navigation ask [supports]
 * rather than combining multisig checks themselves, so a new wallet kind or feature is decided
 * here once.
 */
data class WalletProfile(val kind: WalletKind) {

    fun supports(feature: WalletFeature): Boolean = when (feature) {
        WalletFeature.VIEW_ADDRESSES, WalletFeature.SIGN_PSBT, WalletFeature.EXPORT,
        WalletFeature.CHECK_ADDRESS -> true
        WalletFeature.SIGN_MESSAGE -> kind != WalletKind.MULTISIG
        // These rewrite the stored single-sig wallet record
        WalletFeature.DIFFERENT_ACCOUNTS, WalletFeature.CHANGE_ADDRESS_TYPE -> kind != WalletKind.MULTISIG
        WalletFeature.DELETE -> true
        // Watch-only xpub exports
        WalletFeature.COORDINATOR_EXPORT, WalletFeature.ACCOUNT_KEYS_AND_DESCRIPTORS ->
            kind == WalletKind.SINGLE_SIG
        // A multisig wallet keeps no mnemonic of its own
        WalletFeature.SEED_PHRASE -> kind != WalletKind.MULTISIG
        // Re-derives the seed from the stored mnemonic, which multisig wallets lack
        WalletFeature.PASSPHRASE -> kind != WalletKind.MULTISIG
    }

    companion object {
        /** Profile of a stored wallet, read from its metadata flags. */
        fun of(metadata: WalletMetadata): WalletProfile = WalletProfile(
            kind = if (metadata.isMultisig) WalletKind.MULTISIG else WalletKind.SINGLE_SIG
        )
    }
}
