package com.gorunjinian.metrovault.navigation

import com.gorunjinian.metrovault.data.model.WalletFeature

/** The screen [this] opens from Wallet Details, or null when it is acted on in place. */
internal fun WalletFeature.route(): Route? = when (this) {
    WalletFeature.VIEW_ADDRESSES -> Route.ADDRESSES
    WalletFeature.SIGN_PSBT -> Route.SCAN_PSBT
    WalletFeature.EXPORT -> Route.DESCRIPTORS
    WalletFeature.DIFFERENT_ACCOUNTS -> Route.DIFFERENT_ACCOUNTS
    // Acted on in place, never opened from Wallet Details
    WalletFeature.DELETE -> null
}
