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
