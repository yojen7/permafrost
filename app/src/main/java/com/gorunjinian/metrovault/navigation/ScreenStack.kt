package com.gorunjinian.metrovault.navigation

import android.content.Context
import android.view.View
import com.gorunjinian.metrovault.core.ui.views.DialogRegistry
import com.gorunjinian.metrovault.core.ui.views.SecureEditText

/**
 * Every screen of the app. [opensSession] marks the four that may show while no session is open:
 * the two that open one (setup, unlock), and the two that say none can open (the key is lost, or
 * the device can't hold a vault). It is an allow-list: a screen added later is removed when the
 * session ends unless it says otherwise here.
 */
enum class Route(val opensSession: Boolean = false) {
    SETUP_PASSWORD(opensSession = true),
    UNLOCK(opensSession = true),
    KEY_LOST(opensSession = true),
    UNSUPPORTED(opensSession = true),
    HOME,
    IMPORT_WALLET,
    WALLET_DETAILS,
    ADDRESSES,
    ADDRESS_DETAIL,
    SCAN_PSBT,
    COMPLETE_MNEMONIC,
    ABOUT,
    SETTINGS_SECURITY,
    SETTINGS_ADVANCED,
    DIFFERENT_ACCOUNTS,
    DESCRIPTORS,
}

/**
 * One screen on the [ScreenStack]. Its arguments are its constructor's: nothing is saved or
 * restored (the activity is not recreated when the screen turns, and a new process starts at the
 * screen for the vault's status), so they need no encoding.
 *
 * The view is made when the screen is first shown and kept while the screen is on the stack, so a
 * screen comes back as it was left. It is dropped, with every secret field in it wiped, when the
 * screen leaves the stack.
 */
abstract class Screen(val route: Route) {
    private var view: View? = null

    /** The screen's view, made on first use. */
    fun view(context: Context): View = view ?: createView(context).also { view = it }

    protected abstract fun createView(context: Context): View

    /** The screen is now the one on display. */
    open fun onShow() {}

    /** Another screen covers this one, or it is leaving the stack (then [onRemoved] follows). */
    open fun onHide() {}

    /** Back was pressed on this screen; true when the screen used it itself. */
    open fun onBack(): Boolean = false

    /** The screen has left the stack for good: stop its work and drop what it holds. */
    protected open fun onRemoved() {}

    internal fun removed() {
        onRemoved()
        SecureEditText.wipeAll(view)
        view = null
    }
}

/**
 * The screens of the one activity, the top one on display, with the session gate built in.
 *
 * Session gate (U10-1): while no session is open, only screens that open one stay
 * ([Route.opensSession]). [endSession] removes every other screen and dismisses every open dialog
 * before it returns; MainActivity.onPause calls it, so nothing that needed the session is drawn
 * when the window comes back. The same rule is applied after every push and reset, so a screen
 * that needs a session can't be put up without one either.
 *
 * @param sessionActive whether a session is open, read on the main thread
 * @param display shows the given screen in place of the last one, or nothing for null. Called
 *        only when the top screen changes, and after the stack has changed
 */
class ScreenStack(
    private val sessionActive: () -> Boolean,
    private val display: (Screen?) -> Unit,
) {
    private val screens = ArrayList<Screen>()

    /** The open dialogs; a [com.gorunjinian.metrovault.core.ui.views.SecureDialog] registers here. */
    val dialogs = DialogRegistry()

    val top: Screen? get() = screens.lastOrNull()
    val depth: Int get() = screens.size

    /** Opens [screen] over the one on display. */
    fun push(screen: Screen) = change {
        screens += screen
        emptyList()
    }

    /** Makes [screen] the only one. */
    fun resetTo(screen: Screen) = change {
        val old = screens.toList()
        screens.clear()
        screens += screen
        old
    }

    /** Leaves the screen on display for the one under it. False when there is none under it. */
    fun pop(): Boolean {
        if (screens.size < 2) return false
        change { listOf(screens.removeAt(screens.lastIndex)) }
        return true
    }

    /** Back: the screen on display uses it, or is left. False when neither (the last screen). */
    fun back(): Boolean = top?.onBack() == true || pop()

    /** The session has ended: closes the gate now. Safe to call again. */
    fun endSession() {
        dialogs.dismissAll()
        change { emptyList() }
    }

    /**
     * Applies [edit], then the gate, then tells the screens and the display. [edit] returns the
     * screens it took off the stack.
     */
    private fun change(edit: () -> List<Screen>) {
        val before = top
        val removed = ArrayList(edit())
        if (!sessionActive()) {
            dialogs.dismissAll()
            removed += screens.filterNot { it.route.opensSession }
            screens.retainAll { it.route.opensSession }
        }
        val after = top
        if (before !== after) before?.onHide()
        removed.forEach { it.removed() }
        if (before !== after) {
            display(after)
            after?.onShow()
        }
    }
}
