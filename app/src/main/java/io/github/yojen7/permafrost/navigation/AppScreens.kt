package io.github.yojen7.permafrost.navigation

import android.app.Activity
import android.widget.Toast
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.data.repository.UserPreferencesRepository
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.feature.auth.KeyLostScreen
import io.github.yojen7.permafrost.feature.auth.SetupPasswordScreen
import io.github.yojen7.permafrost.feature.auth.UnlockScreen
import io.github.yojen7.permafrost.feature.auth.UnsupportedScreen
import io.github.yojen7.permafrost.feature.home.HomeScreen
import io.github.yojen7.permafrost.feature.settings.AboutScreen
import io.github.yojen7.permafrost.feature.settings.ChangePasswordScreen
import io.github.yojen7.permafrost.feature.settings.DeleteWalletDialog
import io.github.yojen7.permafrost.feature.settings.SettingsScreen
import io.github.yojen7.permafrost.feature.transaction.SignScreen
import io.github.yojen7.permafrost.feature.wallet.create.ImportWalletScreen
import io.github.yojen7.permafrost.feature.wallet.create.LastWordScreen
import io.github.yojen7.permafrost.feature.wallet.details.AccountsScreen
import io.github.yojen7.permafrost.feature.wallet.details.AddressDetailScreen
import io.github.yojen7.permafrost.feature.wallet.details.AddressesScreen
import io.github.yojen7.permafrost.feature.wallet.details.ExportScreen
import io.github.yojen7.permafrost.feature.wallet.details.PaperBackupScreen
import io.github.yojen7.permafrost.feature.wallet.details.WalletDetailsScreen
import io.github.yojen7.permafrost.feature.wallet.details.WalletRow

/**
 * Every screen of the app and where each one leads: the one place that makes screens and moves
 * between them on the [stack]. A screen gets its moves as callbacks and never sees the stack.
 *
 * @param scope the activity's own, for what runs between two screens; it ends with the activity
 * @param moveForStatus moves to the screen for the vault's status when no session is open
 */
class AppScreens(
    private val activity: Activity,
    private val scope: Scope,
    private val stack: ScreenStack,
    private val preferences: UserPreferencesRepository,
    private val session: AppSession,
    private val moveForStatus: () -> Unit,
) {
    private val wallet = Wallet.getInstance(activity.applicationContext)

    /** The screen for [entry], one of those shown while no session is open. */
    fun entry(entry: Entry): Screen = when (entry.route) {
        Route.SETUP_PASSWORD -> setupPassword()
        Route.UNLOCK -> unlock()
        Route.KEY_LOST -> keyLost()
        else -> unsupported(entry.reason ?: UnsupportedReason.NO_STRONGBOX)
    }

    private fun back() {
        stack.pop()
    }

    private fun setupPassword(wiped: Boolean = false): Screen = SetupPasswordScreen(
        activity,
        onPasswordSet = { stack.resetTo(home()) },
        // The vault was written but the app was locked meanwhile: unlock it
        onInterrupted = { stack.resetTo(unlock()) },
        onUnsupported = { reason -> stack.resetTo(unsupported(reason)) },
        // A vault is there already, which setup refused to replace
        onReroute = moveForStatus,
        onAbout = ::openAbout,
        wiped = wiped,
        // Setup follows a wipe, which cleared the settings on disk: the values in memory go too
    ).also { preferences.reload() }

    private fun unlock(): Screen = UnlockScreen(
        activity,
        // Home, where a wallet is opened by tapping it
        onUnlockSuccess = { stack.resetTo(home()) },
        onDataWiped = {
            // The last allowed wrong password wiped everything: setup, which says so
            stack.resetTo(setupPassword(wiped = true))
        },
        onKeyLost = { stack.resetTo(keyLost()) },
        // Nothing opened, and the vault may be gone (a wipe meanwhile)
        onReroute = moveForStatus,
        onAbout = ::openAbout,
    )

    private fun keyLost(): Screen = KeyLostScreen(
        stack.dialogs,
        onStartOver = {
            scope.launch {
                stack.resetTo(entry(session.startOver()))
            }
        },
        onAbout = ::openAbout,
    )

    private fun unsupported(reason: UnsupportedReason): Screen = UnsupportedScreen(
        reason = reason,
        // Back from the system settings, say, with a screen lock set now
        onResumed = {
            scope.launch {
                val next = session.entryAfterSessionEnd()
                if (next != Entry(Route.UNSUPPORTED, reason)) stack.resetTo(entry(next))
            }
        },
        onAbout = ::openAbout,
    )

    private fun home(): Screen = HomeScreen(
        wallet = wallet,
        dialogs = stack.dialogs,
        // Wipe wallet keys from memory when returning to Home (security)
        onHomeOpened = session::onHomeOpened,
        onWalletOpened = { stack.push(walletDetails()) },
        onImportWallet = { stack.push(importWallet()) },
        onCalculateLastWord = { stack.push(completeMnemonic()) },
        onSettings = { stack.push(settings()) },
        onLock = ::lock,
    )

    /** The lock button: ends the session, and opens Unlock here rather than by the gate. */
    private fun lock() {
        wallet.lock()
        stack.resetTo(unlock())
    }

    // The page and the dialog that need the open vault are made here, so the screen itself takes no
    // wallet and no session: its rows can't show which vault is open
    private fun settings(): Screen = SettingsScreen(
        preferences = preferences,
        dialogs = stack.dialogs,
        onBack = ::back,
        onChangePassword = { stack.push(ChangePasswordScreen(wallet::changePassword, onBack = ::back)) },
        onCalculateLastWord = { stack.push(completeMnemonic()) },
        onDeleteWallet = ::deleteWallet,
        onAbout = ::openAbout,
    )

    private var deleting: DeleteWalletDialog? = null

    /**
     * Delete wallet: the question with the app password. It empties the vault that is open, and
     * only that one: its wallet goes, the vault and its password stay. Nothing here says whether
     * another password opens another vault.
     */
    private fun deleteWallet() {
        // A second quick tap on the row opens no second sheet
        if (deleting?.isShowing == true) return
        deleting = DeleteWalletDialog(
            activity, stack.dialogs,
            check = wallet::checkPassword,
            delete = {
                wallet.deleteVaultWallet().also { deleted ->
                    if (deleted) Toast.makeText(activity, R.string.wallet_deleted, Toast.LENGTH_SHORT).show()
                }
            },
        ).also { it.show() }
    }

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
        onClose = ::back,
        onLock = ::lock,
    )

    /** The screen a row of Wallet details opens. */
    private fun walletScreen(row: WalletRow): Screen = when (row) {
        WalletRow.SIGN -> scanPsbt()
        WalletRow.ADDRESSES -> addresses()
        WalletRow.EXPORT -> export()
        WalletRow.ACCOUNTS -> accounts()
        WalletRow.BACKUP_CHECK -> paperBackup()
    }

    // The screen keeps its view while an address covers it: the branch chosen is there on the way back
    private fun addresses(): Screen = AddressesScreen(
        wallet = wallet,
        onBack = ::back,
        onAddress = { address ->
            wallet.getActiveDerivationPath()?.let { path -> stack.push(AddressDetailScreen(wallet, address, path, onBack = ::back)) }
        },
    )

    private fun scanPsbt(): Screen = SignScreen(activity.application, wallet, onBack = ::back)

    private fun export(): Screen = ExportScreen(wallet = wallet, onBack = ::back)

    private fun accounts(): Screen = AccountsScreen(wallet = wallet, dialogs = stack.dialogs, onBack = ::back, onLock = ::lock)

    private fun paperBackup(): Screen = PaperBackupScreen(wallet = wallet, dialogs = stack.dialogs, onBack = ::back)

    private fun completeMnemonic(): Screen = LastWordScreen(stack.dialogs, onBack = ::back)

    /** From Settings, and from each screen that comes before a password. */
    private fun openAbout() = stack.push(AboutScreen(onBack = ::back))
}
