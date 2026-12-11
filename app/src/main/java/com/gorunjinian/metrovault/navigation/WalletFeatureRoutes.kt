package com.gorunjinian.metrovault.navigation

import androidx.navigation.NavHostController
import com.gorunjinian.metrovault.data.model.WalletFeature
import com.gorunjinian.metrovault.domain.Wallet

/**
 * Open [feature] for the active wallet. Does nothing when no wallet is open or the feature is no
 * screen. Wallet Details and the wallet-card shortcuts both navigate through here, so they can't
 * disagree about where a feature leads.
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
    WalletFeature.EXPORT -> Screen.ExportOptions.route
    WalletFeature.DIFFERENT_ACCOUNTS -> Screen.DifferentAccounts.route
    WalletFeature.CHANGE_ADDRESS_TYPE -> Screen.AddressType.route
    // Reached from Export Options or acted on in place, never from Wallet Details or a shortcut
    WalletFeature.DELETE,
    WalletFeature.SEED_PHRASE -> null
    // The shortcut opens the passphrase dialog on the wallet card, then Wallet Details
    WalletFeature.PASSPHRASE -> null
}
