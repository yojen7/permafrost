package io.github.yojen7.permafrost.navigation

import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.storage.Vault

/**
 * The screen to show while no session is open: one of the four that [Route.opensSession], and for
 * the unsupported screen its [reason].
 */
data class Entry(val route: Route, val reason: UnsupportedReason? = null)

/** The screen for the vault's [status] while no session is open. */
fun entryFor(status: Vault.Status): Entry = when (status) {
    Vault.Status.Ready -> Entry(Route.UNLOCK)
    Vault.Status.Fresh -> Entry(Route.SETUP_PASSWORD)
    Vault.Status.KeyLost -> Entry(Route.KEY_LOST)
    is Vault.Status.Unsupported -> Entry(Route.UNSUPPORTED, status.reason)
}

/**
 * Where to go once there is no session: to [target] (Unlock, or setup when no vault is left),
 * unless [current] is that screen already, in which case null. A lock from inside the app opens
 * Unlock itself, and needs no second Unlock; but when that lock ends the session after a duress
 * unlock, [target] is setup and the move is still made. Screens are compared without their
 * arguments. [current] is null when the gate has left nothing on display.
 */
internal fun moveAfterSessionEnd(target: Route, current: Route?): Route? =
    target.takeIf { it != current }
