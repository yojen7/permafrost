package com.gorunjinian.metrovault.navigation

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.gorunjinian.metrovault.app.AppVault
import com.gorunjinian.metrovault.domain.Wallet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext

/**
 * App-level session orchestration: where an unlock leads and what follows the
 * end of a session.
 *
 * Post-unlock moves are emitted as [NavigationEvent]s; AppNavigation collects
 * them and drives the NavController.
 */
class AppSessionViewModel(application: Application) : AndroidViewModel(application) {

    private val wallet: Wallet by lazy { Wallet.getInstance(application.applicationContext) }
    private val vault = AppVault.get(application)

    sealed interface NavigationEvent {
        /** Unlock: land on Home, clearing the unlock screen. */
        data object ToHome : NavigationEvent
    }

    private val _navigationEvents = Channel<NavigationEvent>(Channel.BUFFERED)
    val navigationEvents = _navigationEvents.receiveAsFlow()

    /**
     * Whether a session is open. It turns false the moment one ends, inside
     * MainActivity.onPause among other places; AppNavigation's session gate reads it.
     */
    val isSessionActive: StateFlow<Boolean> = vault.sessions.isActive

    /**
     * Where the app goes while no session is open, from the vault's status: Unlock, setup when there
     * is no vault (a duress session has just ended, say, and the status has cleared what it left),
     * or the screens for a lost key and an unsupported device. AppNavigation asks whenever a session
     * ends, a lock from inside the app included, and whenever its session gate closes, in whatever
     * lifecycle state the app is in; any screen that needs a session has already left the
     * composition by then.
     */
    suspend fun routeAfterSessionEnd(): String = withContext(Dispatchers.IO) { routeFor(vault.status()) }

    /**
     * "Start over" after the key was lost: wipe what is left, if a fresh look still finds the key lost
     * ([com.gorunjinian.metrovault.core.storage.Vault.startOver]); then where the status leads: setup
     * (or why it can't run) after a wipe, Unlock when the vault turned out to be fine.
     */
    suspend fun startOver(): String = withContext(Dispatchers.IO) {
        vault.startOver()
        routeFor(vault.status())
    }

    /** Post-unlock: Home, where a wallet is opened by tapping it. */
    fun onUnlockSuccess() {
        _navigationEvents.trySend(NavigationEvent.ToHome)
    }

    /** Wipe loaded wallet keys from memory when returning to Home (security). */
    fun onHomeOpened() {
        wallet.unloadAllWalletKeys()
    }
}
