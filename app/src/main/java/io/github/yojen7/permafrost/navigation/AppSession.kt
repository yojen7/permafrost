package io.github.yojen7.permafrost.navigation

import android.content.Context
import io.github.yojen7.permafrost.app.AppVault
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Dispatcher
import io.github.yojen7.permafrost.core.run.ReadState
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.domain.Wallet

/**
 * App-level session orchestration: what follows the end of a session. It holds no state of its
 * own, only the app's one vault and wallet, so each activity makes its own.
 *
 * @param application the application context
 */
class AppSession internal constructor(private val vault: io.github.yojen7.permafrost.core.storage.Vault, walletProvider: () -> Wallet) {

    constructor(application: Context) : this(AppVault.get(application), { Wallet.getInstance(application) })

    private val wallet: Wallet by lazy(walletProvider)

    /**
     * Whether a session is open. It turns false the moment one ends, inside
     * MainActivity.onPause among other places; MainActivity closes the session gate on it.
     */
    val isSessionActive: ReadState<Boolean> = vault.sessions.isActive

    /** Count ends separately so a replacement is visible even if the session stays active. */
    internal fun followEnds(scope: Scope, main: Dispatcher, onEnd: () -> Unit) =
        followSessionEnds(scope, main, vault.sessions, onEnd)

    /** Authoritative check under [io.github.yojen7.permafrost.core.storage.Sessions]'s lock. */
    fun hasOpenSession(): Boolean = vault.sessions.current() != null

    /**
     * Where the app goes while no session is open, from the vault's status: Unlock (after a duress
     * session too: it left a replacement vault, F-139), setup when there is no vault (a duress
     * session kept in memory has just ended, for a vault set up before F-139 or a replacement that
     * could not be written, and the status has cleared what it left), or the screens for a lost key
     * and an unsupported device. MainActivity asks whenever a session
     * ends, a lock from inside the app included, and whenever the session gate leaves nothing on
     * display, in whatever lifecycle state the app is in; any screen that needs a session has
     * already left the stack by then.
     */
    suspend fun entryAfterSessionEnd(): Entry = withContext(Dispatch.background) { entryFor(vault.status()) }

    /**
     * "Start over" after the key was lost: wipe what is left, if a fresh look still finds the key lost
     * ([io.github.yojen7.permafrost.core.storage.Vault.startOver]); then where the status leads: setup
     * (or why it can't run) after a wipe, Unlock when the vault turned out to be fine.
     */
    suspend fun startOver(): Entry = withContext(Dispatch.background) {
        val erased = vault.startOver()
        val status = vault.status()
        entryFor(if (!erased && status == io.github.yojen7.permafrost.core.storage.Vault.Status.KeyLost)
            io.github.yojen7.permafrost.core.storage.Vault.Status.Unsupported(
                io.github.yojen7.permafrost.core.storage.UnsupportedReason.CLEANUP_FAILED)
        else status)
    }

    /** Returning from a loaded wallet requires a new unlock before its keys can be derived again. */
    fun onHomeOpened() {
        if (!vault.sessions.closeAfterWalletUse()) wallet.unloadAllWalletKeys()
    }
}
