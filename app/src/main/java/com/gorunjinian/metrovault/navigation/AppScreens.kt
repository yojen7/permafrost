package com.gorunjinian.metrovault.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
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
import com.gorunjinian.metrovault.feature.settings.SettingsScreen
import com.gorunjinian.metrovault.feature.transaction.SignScreen
import com.gorunjinian.metrovault.feature.wallet.create.ImportWalletScreen
import com.gorunjinian.metrovault.feature.wallet.create.LastWordScreen
import com.gorunjinian.metrovault.feature.wallet.details.AccountsScreen
import com.gorunjinian.metrovault.feature.wallet.details.AddressDetailScreen
import com.gorunjinian.metrovault.feature.wallet.details.AddressesScreen
import com.gorunjinian.metrovault.feature.wallet.details.ExportScreen
import com.gorunjinian.metrovault.feature.wallet.details.WalletDetailsScreen
import com.gorunjinian.metrovault.feature.wallet.details.WalletRow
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

    private fun setupPassword(): Screen = SetupPasswordScreen(
        activity,
        onPasswordSet = { stack.resetTo(home()) },
        // The vault was written but the app was locked meanwhile: unlock it
        onInterrupted = { stack.resetTo(unlock()) },
        onUnsupported = { reason -> stack.resetTo(unsupported(reason)) },
        // A vault is there already, which setup refused to replace
        onReroute = moveForStatus
    )

    private fun unlock(): Screen = UnlockScreen(
        activity,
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

    private fun keyLost(): Screen = KeyLostScreen(
        stack.dialogs,
        onStartOver = {
            scope.launch {
                val next = session.startOver()
                preferences.reload()
                stack.resetTo(entry(next))
            }
        }
    )

    private fun unsupported(reason: UnsupportedReason): Screen = UnsupportedScreen(
        reason = reason,
        // Back from the system settings, say, with a screen lock set now
        onResumed = {
            scope.launch {
                val next = session.entryAfterSessionEnd()
                if (next != Entry(Route.UNSUPPORTED, reason)) stack.resetTo(entry(next))
            }
        }
    )

    private fun home(): Screen = HomeScreen(
        wallet = wallet,
        dialogs = stack.dialogs,
        // Wipe wallet keys from memory when returning to Home (security)
        onHomeOpened = session::onHomeOpened,
        onWalletOpened = { stack.push(walletDetails()) },
        onImportWallet = { stack.push(importWallet()) },
        onSettings = { stack.push(settings()) },
        // The lock button has ended the session; Unlock is opened here, not by the gate
        onLock = { stack.resetTo(unlock()) },
    )

    // Change password, Keep screen on and Delete all wallets open the screens that hold them until
    // they are dialogs of this one
    private fun settings(): Screen = SettingsScreen(
        preferences = preferences,
        onBack = ::back,
        onChangePassword = { stack.push(securitySettings()) },
        onKeepScreenOn = { stack.push(securitySettings()) },
        onCalculateLastWord = { stack.push(completeMnemonic()) },
        onDeleteAllWallets = { stack.push(advancedSettings()) },
        onAbout = { stack.push(about()) },
    )

    private fun importWallet(): Screen = ImportWalletScreen(
        activity.application,
        stack.dialogs,
        onBack = ::back,
        // Called from the screen's own scope, with the wallet list reloaded: an import that ends
        // after the screen has left the stack (the session ended meanwhile) moves nothing
        onImported = { stack.resetTo(home()) }
    )

    private fun walletDetails(): Screen = WalletDetailsScreen(
        wallet = wallet,
        dialogs = stack.dialogs,
        // Nothing opens when no wallet is open
        onOpen = { row -> if (wallet.getActiveWalletId() != null) stack.push(walletScreen(row)) },
        onBack = ::back,
    )

    /** The screen a row of Wallet details opens. */
    private fun walletScreen(row: WalletRow): Screen = when (row) {
        WalletRow.SIGN -> scanPsbt()
        WalletRow.ADDRESSES -> addresses()
        WalletRow.EXPORT -> export()
        WalletRow.ACCOUNTS -> accounts()
    }

    // The screen keeps its view while an address covers it: the branch chosen is there on the way back
    private fun addresses(): Screen = AddressesScreen(
        wallet = wallet,
        onBack = ::back,
        onAddress = { address ->
            wallet.getActiveDerivationPath()?.let { path -> stack.push(AddressDetailScreen(address, path, onBack = ::back)) }
        },
    )

    private fun scanPsbt(): Screen = SignScreen(activity.application, onBack = ::back)

    private fun export(): Screen = ExportScreen(wallet = wallet, onBack = ::back)

    private fun accounts(): Screen = AccountsScreen(wallet = wallet, dialogs = stack.dialogs, onBack = ::back)

    private fun completeMnemonic(): Screen = LastWordScreen(stack.dialogs, onBack = ::back)

    private fun about(): Screen = compose(Route.ABOUT) { AboutScreen(onBack = ::back) }

    private fun securitySettings(): Screen = compose(Route.SETTINGS_SECURITY) {
        SecuritySettingsScreen(wallet = wallet, userPreferencesRepository = preferences, onBack = ::back)
    }

    private fun advancedSettings(): Screen = compose(Route.SETTINGS_ADVANCED) {
        AdvancedSettingsScreen(wallet = wallet, userPreferencesRepository = preferences, onBack = ::back)
    }
}
