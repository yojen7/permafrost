package io.github.yojen7.permafrost.navigation

import android.content.Context
import android.view.View
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureEditText

/**
 * Every screen of the app. [opensSession] marks the four the app goes to while no session is open:
 * the two that open one (setup, unlock), and the two that say none can open (the key is lost, or
 * the device can't hold a vault). [staysWithoutSession] marks those and About, which opens over
 * them and shows nothing of a vault. Both are allow-lists: a screen added later is removed when
 * the session ends unless it says otherwise here.
 */
enum class Route(val opensSession: Boolean = false, val staysWithoutSession: Boolean = opensSession) {
    SETUP_PASSWORD(opensSession = true),
    UNLOCK(opensSession = true),
    KEY_LOST(opensSession = true),
    UNSUPPORTED(opensSession = true),
    HOME,
    IMPORT_WALLET,
    WALLET_DETAILS,
    BACKUP_CHECK,
    ADDRESSES,
    ADDRESS_DETAIL,
    SCAN_PSBT,
    COMPLETE_MNEMONIC,
    ABOUT(staysWithoutSession = true),
    SETTINGS,
    CHANGE_PASSWORD,
    DIFFERENT_ACCOUNTS,
    DESCRIPTORS,
}

/**
 * One screen on the [ScreenStack]. Its arguments are its constructor's: nothing is saved or
 * restored (the activity is not recreated when the screen turns, and a new activity or process
 * starts at the screen for the vault's status), so they need no encoding.
 *
 * The view is made when the screen is first shown and kept while the screen is on the stack, so a
 * screen comes back as it was left. It is dropped, with every secret field in it wiped, when the
 * screen leaves the stack.
 */
abstract class Screen(val route: Route) {
    private var view: View? = null

    fun view(context: Context): View = view ?: createView(context).also { view = it }

    protected abstract fun createView(context: Context): View

    /** The screen is now the one on display. */
    open fun onShow() {}

    /** Another screen covers this one, or it is leaving the stack (then [onRemoved] follows). */
    open fun onHide() {}

    /**
     * The screen is on display with the app in the foreground: called when it is shown there, and
     * each time the app comes back to it.
     */
    open fun onResume() {}

    /** The app is leaving the foreground with this screen on display. */
    open fun onPause() {}

    /** Back was pressed on this screen; true when the screen used it itself. */
    open fun onBack(): Boolean = false

    /**
     * Whether Back is this screen's own even with no screen under it: a first screen with a step
     * of its own to go back to. Without it, Back on the last screen is the system's and leaves the
     * app. A screen whose answer changes says so with [backChanged].
     */
    open val wantsBack: Boolean get() = false

    /** [wantsBack] has changed. */
    protected fun backChanged() {
        onBackChanged?.invoke()
    }

    // Set by the stack while the screen is on it
    internal var onBackChanged: (() -> Unit)? = null

    /** The screen has left the stack for good: stop its work and drop what it holds. */
    protected open fun onRemoved() {}

    /** Empties every secret field of the screen. */
    internal fun wipeSecrets() = SecureEditText.wipeAll(view)

    internal fun removed() {
        onBackChanged = null
        onRemoved()
        wipeSecrets()
        view = null
    }
}

/**
 * The screens of the one activity, the top one on display, with the session gate built in.
 *
 * Session gate: while no session is open, only screens that need none stay
 * ([Route.staysWithoutSession]). [endSession] and [pause] remove every other screen and dismiss
 * every open dialog before returning; `MainActivity.onPause` calls [pause], so nothing that needed the
 * session is drawn when the window comes back. The same rule is applied after every push and
 * reset, so a screen that needs a session can't be put up without one either.
 *
 * Leaving the foreground ([pause]) also empties every secret field of the screens that stay: a
 * password typed on Unlock or setup does not wait there for whoever opens the app next.
 *
 * @param sessionActive whether a session is open, read on the main thread
 * @param display shows the given screen in place of the last one, or nothing for null. Called
 *        only when the top screen changes, and after the stack has changed
 * @param backChanged [handlesBack] may have changed while the same screen stays on display
 */
class ScreenStack(
    private val sessionActive: () -> Boolean,
    private val backChanged: () -> Unit = {},
    private val display: (Screen?) -> Unit,
) {
    private val screens = ArrayList<Screen>()

    /** The open dialogs; a [io.github.yojen7.permafrost.core.ui.views.SecureDialog] registers here. */
    val dialogs = DialogRegistry()

    val top: Screen? get() = screens.lastOrNull()
    val depth: Int get() = screens.size

    /**
     * Whether Back is the app's: there is a screen to go back to, or the one on display wants Back
     * for itself. When false, Back is left to the system, which leaves the app.
     */
    val handlesBack: Boolean get() = screens.size > 1 || top?.wantsBack == true

    // Whether the app is in the foreground (between the activity's onResume and onPause)
    private var resumed = false

    fun push(screen: Screen) = change {
        screens += added(screen)
        emptyList()
    }

    fun resetTo(screen: Screen) = change {
        val old = screens.toList()
        screens.clear()
        screens += added(screen)
        old
    }

    /**
     * To the [screen] for the vault's status, once a session has ended, unless it is on display. An
     * About that was opened from Settings may be: it outlives the session, and gives way here.
     */
    fun enter(entry: Entry, screen: (Entry) -> Screen) {
        if (entry.route != top?.route) resetTo(screen(entry))
    }

    private fun added(screen: Screen): Screen {
        screen.onBackChanged = { if (screen === top) backChanged() }
        return screen
    }

    /** Leaves the screen on display for the one under it. False when there is none under it. */
    fun pop(): Boolean {
        if (screens.size < 2) return false
        change { listOf(screens.removeAt(screens.lastIndex)) }
        return true
    }

    /** Back: the screen on display uses it, or is left. False when neither (the last screen). */
    fun back(): Boolean = top?.onBack() == true || pop()

    /** The app is in the foreground: from the activity's onResume. */
    fun resume() {
        resumed = true
        top?.onResume()
    }

    /**
     * The app is leaving the foreground, from the activity's onPause, after the session was ended:
     * closes the gate unconditionally (as [endSession]), and empties every secret field of the
     * screens that stay, before it returns.
     */
    fun pause() {
        resumed = false
        top?.onPause()
        dialogs.dismissAll()
        change(ended = true) { emptyList() }
        screens.forEach { it.wipeSecrets() }
    }

    /**
     * A session has ended: closes the gate now, whether or not another has opened since (its
     * screens come after this call, never before). Safe to call again.
     */
    fun endSession() {
        dialogs.dismissAll()
        change(ended = true) { emptyList() }
    }

    /**
     * Applies [edit], then the gate (always when a session has [ended], else when none is open),
     * then tells the screens and the display. [edit] returns the screens it took off the stack.
     */
    private fun change(ended: Boolean = false, edit: () -> List<Screen>) {
        val before = top
        val removed = ArrayList(edit())
        if (ended || !sessionActive()) {
            dialogs.dismissAll()
            removed += screens.filterNot { it.route.staysWithoutSession }
            screens.retainAll { it.route.staysWithoutSession }
        }
        val after = top
        if (before !== after) before?.onHide()
        removed.forEach { it.removed() }
        if (before !== after) {
            display(after)
            after?.onShow()
            if (resumed) after?.onResume()
        }
    }
}
