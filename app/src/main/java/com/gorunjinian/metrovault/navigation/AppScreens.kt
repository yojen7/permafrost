package com.gorunjinian.metrovault.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.lifecycleScope
import com.gorunjinian.metrovault.core.storage.UnsupportedReason
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.feature.auth.KeyLostScreen
import com.gorunjinian.metrovault.feature.auth.SetupPasswordScreen
import com.gorunjinian.metrovault.feature.auth.UnlockScreen
import com.gorunjinian.metrovault.feature.auth.UnsupportedScreen
import com.gorunjinian.metrovault.feature.home.HomeScreen
import com.gorunjinian.metrovault.feature.settings.AboutScreen
import com.gorunjinian.metrovault.feature.settings.AdvancedSettingsScreen
import com.gorunjinian.metrovault.feature.settings.SecuritySettingsScreen
import com.gorunjinian.metrovault.feature.transaction.ScanPSBTScreen
import com.gorunjinian.metrovault.feature.wallet.create.CompleteMnemonicScreen
import com.gorunjinian.metrovault.feature.wallet.create.ImportWalletScreen
import com.gorunjinian.metrovault.feature.wallet.details.AddressDetailScreen
import com.gorunjinian.metrovault.feature.wallet.details.AddressesScreen
import com.gorunjinian.metrovault.feature.wallet.details.DescriptorsScreen
import com.gorunjinian.metrovault.feature.wallet.details.DifferentAccountsScreen
import com.gorunjinian.metrovault.feature.wallet.details.WalletDetailsScreen
import kotlinx.coroutines.launch

/**
 * Every screen of the app and where each one leads: the one place that makes screens and moves
 * between them on the [stack]. A screen gets its moves as callbacks and never sees the stack.
 *
 * Each function below makes one screen. While the port runs, those not ported yet wrap their
 * Compose screen ([ComposeScreen]); porting a screen replaces the body of its function.
 *
 * @param moveForStatus moves to the screen for the vault's status when no session is open
 */
class AppScreens(
    private val activity: ComponentActivity,
    private val stack: ScreenStack,
    private val preferences: UserPreferencesRepository,
    private val session: AppSessionViewModel,
    private val moveForStatus: () -> Unit,
) {
    private val wallet = Wallet.getInstance(activity.applicationContext)
    private val scope get() = activity.lifecycleScope

    /** The screen for [entry], one of those shown while no session is open. */
    fun entry(entry: Entry): Screen = when (entry.route) {
        Route.SETUP_PASSWORD -> setupPassword()
        Route.UNLOCK -> unlock()
        Route.KEY_LOST -> keyLost()
        else -> unsupported(entry.reason ?: UnsupportedReason.NO_STRONGBOX)
    }

    private fun compose(route: Route, content: @Composable () -> Unit): Screen =
        ComposeScreen(route, activity, content)

    private fun back() {
        stack.pop()
    }

    private fun setupPassword(): Screen = compose(Route.SETUP_PASSWORD) {
        SetupPasswordScreen(
            onPasswordSet = { stack.resetTo(home()) },
            // The vault was written but the app was locked meanwhile: unlock it
            onInterrupted = { stack.resetTo(unlock()) },
            onUnsupported = { reason -> stack.resetTo(unsupported(reason)) },
            // A vault is there already, which setup refused to replace
            onReroute = moveForStatus
        )
    }

    private fun unlock(): Screen = compose(Route.UNLOCK) {
        UnlockScreen(
            // Home, where a wallet is opened by tapping it
            onUnlockSuccess = { stack.resetTo(home()) },
            onDataWiped = {
                // The last allowed wrong password wiped everything: setup
                preferences.reload()
                stack.resetTo(setupPassword())
            },
            onKeyLost = { stack.resetTo(keyLost()) },
            // Nothing opened and the vault may be gone (a duress unlock cut short by a lock)
            onReroute = moveForStatus
        )
    }

    private fun keyLost(): Screen = compose(Route.KEY_LOST) {
        KeyLostScreen(
            onStartOver = {
                scope.launch {
                    val next = session.startOver()
                    preferences.reload()
                    stack.resetTo(entry(next))
                }
            }
        )
    }

    private fun unsupported(reason: UnsupportedReason): Screen = compose(Route.UNSUPPORTED) {
        UnsupportedScreen(
            reason = reason,
            // Back from the system settings, say, with a screen lock set now
            onResumed = {
                scope.launch {
                    val next = session.entryAfterSessionEnd()
                    if (next != Entry(Route.UNSUPPORTED, reason)) stack.resetTo(entry(next))
                }
            }
        )
    }

    private fun home(): Screen = compose(Route.HOME) {
        // Wipe wallet keys from memory when returning to Home (security)
        LaunchedEffect(Unit) {
            session.onHomeOpened()
        }
        HomeScreen(
            wallet = wallet,
            userPreferencesRepository = preferences,
            onWalletOpened = { stack.push(walletDetails()) },
            onImportWallet = { stack.push(importWallet()) },
            // The lock button has ended the session; Unlock is opened here, not by the gate
            onLock = { stack.resetTo(unlock()) },
            onCompleteMnemonic = { stack.push(completeMnemonic()) },
            onSecuritySettings = { stack.push(securitySettings()) },
            onAdvancedSettings = { stack.push(advancedSettings()) },
            onAbout = { stack.push(about()) }
        )
    }

    private fun importWallet(): Screen = compose(Route.IMPORT_WALLET) {
        ImportWalletScreen(
            onBack = ::back,
            onWalletImported = {
                scope.launch {
                    wallet.refreshWallets()
                    stack.resetTo(home())
                }
            }
        )
    }

    private fun walletDetails(): Screen = compose(Route.WALLET_DETAILS) {
        WalletDetailsScreen(
            wallet = wallet,
            userPreferencesRepository = preferences,
            // Nothing opens when no wallet is open, or for a feature that is no screen
            onOpenFeature = { feature ->
                val route = feature.route()
                if (wallet.getActiveWalletId() != null && route != null) stack.push(walletFeature(route))
            },
            onLock = { stack.resetTo(unlock()) },
            onBack = ::back
        )
    }

    /** The screen of a wallet feature, by the route its WalletFeature gives. */
    private fun walletFeature(route: Route): Screen = when (route) {
        Route.ADDRESSES -> addresses()
        Route.SCAN_PSBT -> scanPsbt()
        Route.DESCRIPTORS -> descriptors()
        Route.DIFFERENT_ACCOUNTS -> differentAccounts()
        else -> error("$route is no wallet feature")
    }

    private fun addresses(): Screen {
        // The tab to come back to from an address: receive (0) or change (1)
        var tab = 0
        return compose(Route.ADDRESSES) {
            AddressesScreen(
                wallet = wallet,
                initialTabIndex = tab,
                onBack = ::back,
                onAddressSelected = { address, index, isChange ->
                    tab = if (isChange) 1 else 0
                    stack.push(addressDetail(address, index, isChange))
                }
            )
        }
    }

    private fun addressDetail(address: String, index: Int, isChange: Boolean): Screen = compose(Route.ADDRESS_DETAIL) {
        AddressDetailScreen(
            wallet = wallet,
            address = address,
            addressIndex = index,
            isChange = isChange,
            onBack = ::back
        )
    }

    private fun scanPsbt(): Screen = compose(Route.SCAN_PSBT) { ScanPSBTScreen(onBack = ::back) }

    private fun descriptors(): Screen = compose(Route.DESCRIPTORS) { DescriptorsScreen(wallet = wallet, onBack = ::back) }

    private fun differentAccounts(): Screen =
        compose(Route.DIFFERENT_ACCOUNTS) { DifferentAccountsScreen(wallet = wallet, onBack = ::back) }

    private fun completeMnemonic(): Screen = compose(Route.COMPLETE_MNEMONIC) { CompleteMnemonicScreen(onBack = ::back) }

    private fun about(): Screen = compose(Route.ABOUT) { AboutScreen(onBack = ::back) }

    private fun securitySettings(): Screen = compose(Route.SETTINGS_SECURITY) {
        SecuritySettingsScreen(wallet = wallet, userPreferencesRepository = preferences, onBack = ::back)
    }

    private fun advancedSettings(): Screen = compose(Route.SETTINGS_ADVANCED) {
        AdvancedSettingsScreen(wallet = wallet, userPreferencesRepository = preferences, onBack = ::back)
    }
}
