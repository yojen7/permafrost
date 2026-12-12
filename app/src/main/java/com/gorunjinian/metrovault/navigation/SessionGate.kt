package com.gorunjinian.metrovault.navigation

import com.gorunjinian.metrovault.core.storage.Vault

/**
 * The screens shown while no session is active: the two that open one (setup, unlock), and the two
 * that say none can open (the key is lost, or the device can't hold a vault).
 */
internal val SESSION_ENTRY_ROUTES = setOf(
    Screen.SetupPassword.route, Screen.Unlock.route, Screen.KeyLost.route, Screen.Unsupported.route
)

/**
 * Whether AppNavigation may compose its NavHost. With a session, always. Without one, only on a
 * screen that opens a session: any other screen is left out of the composition, and an opaque
 * surface stands in for it until the move to Unlock or setup is made. AppNavigation sets the graph
 * before asking, so the route is known from the first composition on, the one after a recreation
 * included; a null route is not a screen that opens a session, and is left out too.
 */
internal fun showsNavHost(sessionActive: Boolean, route: String?): Boolean =
    sessionActive || route in SESSION_ENTRY_ROUTES

/**
 * Where to navigate once there is no session: to [target] (Unlock, or setup when no vault is left),
 * unless [current] is that screen already, in which case null. A lock from inside the app opens
 * Unlock itself, and needs no second Unlock entry; but when that lock ends the session after a
 * duress unlock, [target] is setup and the move is still made. Routes are compared without their
 * arguments ([current] is the destination's pattern).
 */
internal fun moveAfterSessionEnd(target: String, current: String?): String? =
    target.takeIf { it.substringBefore('?') != current?.substringBefore('?') }

/** The screen for the vault's [status] while no session is open. */
fun routeFor(status: Vault.Status): String = when (status) {
    Vault.Status.Ready -> Screen.Unlock.route
    Vault.Status.Fresh -> Screen.SetupPassword.route
    Vault.Status.KeyLost -> Screen.KeyLost.route
    is Vault.Status.Unsupported -> Screen.Unsupported.createRoute(status.reason)
}
