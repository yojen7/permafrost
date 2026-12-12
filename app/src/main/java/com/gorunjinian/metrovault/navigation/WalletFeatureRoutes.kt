package com.gorunjinian.metrovault.navigation

import androidx.navigation.NavHostController
import com.gorunjinian.metrovault.data.model.WalletFeature
import com.gorunjinian.metrovault.domain.Wallet

/**
 * Open [feature] for the active wallet, from Wallet Details. Does nothing when no wallet is open
 * or the feature is no screen.
 */
fun NavHostController.openWalletFeature(wallet: Wallet, feature: WalletFeature) {
    if (wallet.getActiveWalletId() == null) return
    val route = feature.route() ?: return
    navigate(route)
}

/** The screen [this] opens, or null when it is acted on in place. */
internal fun WalletFeature.route(): String? = when (this) {
    WalletFeature.VIEW_ADDRESSES -> Screen.Addresses.createRoute()
    WalletFeature.SIGN_PSBT -> Screen.ScanPSBT.route
    WalletFeature.EXPORT -> Screen.Descriptors.route
    WalletFeature.DIFFERENT_ACCOUNTS -> Screen.DifferentAccounts.route
    // Acted on in place, never opened from Wallet Details
    WalletFeature.DELETE -> null
}
