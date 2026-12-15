package io.github.yojen7.permafrost.feature.auth

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/** What the unsupported screen says for each [UnsupportedReason]. */
fun unsupportedReasonText(reason: UnsupportedReason): String = when (reason) {
    UnsupportedReason.NO_STRONGBOX ->
        "Permafrost keeps seeds only under a key in a StrongBox secure element, and this device " +
            "does not report one. There is no software fallback."
    UnsupportedReason.NO_SCREEN_LOCK ->
        "Set a screen lock (PIN or password) in the system settings, then open Permafrost again."
    UnsupportedReason.KEY_REFUSED -> "The secure element refused the key."
}

/**
 * Tells a resume that follows a pause from the resume that comes as a screen is first shown (a
 * screen shown while the app is in the foreground is told onResume at once).
 */
internal class ResumeAfterPause {
    private var paused = false

    fun onPause() {
        paused = true
    }

    /** Whether this resume follows a pause seen here. */
    fun onResume(): Boolean = paused.also { paused = false }
}

/**
 * In place of setup when this device can't hold a vault. There is no way forward from here, and the
 * screen stays until the user leaves the app and comes back: [onResumed] runs only for a resume
 * after a pause, not as the screen is shown. The status can't know of a key the secure element
 * refused, so asking it at once would send the app straight back to setup, the reason unread.
 */
class UnsupportedScreen(
    private val reason: UnsupportedReason,
    private val onResumed: () -> Unit,
) : Screen(Route.UNSUPPORTED) {
    private val resumes = ResumeAfterPause()

    override fun createView(context: Context): View =
        messagePage(context, context.getString(R.string.unsupported_title), unsupportedReasonText(reason))

    override fun onPause() = resumes.onPause()

    // Coming back with a screen lock set, say, the reason may be gone
    override fun onResume() {
        if (resumes.onResume()) onResumed()
    }
}

/** What "Start over" asks before it erases: the same whatever vaults existed. */
const val START_OVER_TITLE = "Erase the stored wallet?"
const val START_OVER_TEXT = "Start over erases the stored wallet from this device for good. " +
    "It can then be restored only from your paper seed."

/**
 * The vault's key is gone, whatever vaults existed. "Start over" asks first, then wipes what is left
 * (only if the key is still found lost).
 */
class KeyLostScreen(
    private val dialogs: DialogRegistry,
    private val onStartOver: () -> Unit,
) : Screen(Route.KEY_LOST) {
    private var confirm: SecureDialog? = null

    override fun createView(context: Context): View = messagePage(
        context,
        context.getString(R.string.key_lost_title),
        context.getString(R.string.key_lost_body) + "\n\n" + context.getString(R.string.key_lost_restore),
    ).also { page ->
        val startOver = page.findViewById<Button>(R.id.message_action)
        startOver.setText(R.string.start_over)
        startOver.visibility = View.VISIBLE
        startOver.setOnClickListener {
            if (confirm?.isShowing == true) return@setOnClickListener
            confirm = SecureDialog(context, dialogs).apply {
                setTitle(START_OVER_TITLE)
                setMessage(START_OVER_TEXT)
                setNegative()
                setPositive(context.getString(R.string.erase), danger = true) {
                    dismiss()
                    // Once: the move to setup follows
                    startOver.isEnabled = false
                    onStartOver()
                }
                show()
            }
        }
    }

    override fun onRemoved() {
        confirm = null
    }
}

/** A page that only says something: [title], [text] under it, and room for one action. */
private fun messagePage(context: Context, title: String, text: String): View =
    authPage(context, R.layout.screen_message).also { page ->
        page.findViewById<TextView>(R.id.message_title).text = title
        page.findViewById<TextView>(R.id.message_text).text = text
    }
