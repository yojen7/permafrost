package com.gorunjinian.metrovault.navigation

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.gorunjinian.metrovault.core.crypto.SessionKeyManager
import com.gorunjinian.metrovault.core.logging.AppLog
import com.gorunjinian.metrovault.core.storage.SecureStorage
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
    private val secureStorage: SecureStorage by lazy { SecureStorage(application.applicationContext) }
    private val sessionKeyManager = SessionKeyManager.getInstance()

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
    val isSessionActive: StateFlow<Boolean> = sessionKeyManager.isSessionActive

    /**
     * Where the app goes while no session is open: Unlock, or setup when no main
     * password exists any more (a duress session has just ended, and the app is a
     * fresh install now). AppNavigation asks whenever a session ends, a lock from
     * inside the app included, and whenever its session gate closes, in whatever
     * lifecycle state the app is in; any screen that needs a session has already
     * left the composition by then.
     */
    suspend fun routeAfterSessionEnd(): String {
        AppLog.d(TAG) { "No session - choosing between unlock and setup" }
        val provisioned = withContext(Dispatchers.IO) {
            if (secureStorage.hasMainPassword()) {
                true
            } else {
                // A duress session just ended. Anything it wrote to
                // disk (settings) must not leak
                // into the vault about to be set up.
                secureStorage.wipeResidueIfUnprovisioned()
                false
            }
        }
        return if (provisioned) Screen.Unlock.route else Screen.SetupPassword.route
    }

    /** Post-unlock: Home, where a wallet is opened by tapping it. */
    fun onUnlockSuccess() {
        _navigationEvents.trySend(NavigationEvent.ToHome)
    }

    /** Wipe loaded wallet keys from memory when returning to Home (security). */
    fun onHomeOpened() {
        wallet.unloadAllWalletKeys()
    }

    private companion object {
        private const val TAG = "AppSessionViewModel"
    }
}
