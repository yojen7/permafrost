package io.github.yojen7.permafrost.feature.auth

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.app.AppVault
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.views.ConfirmDialog
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.setLook
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/** What the unsupported screen says for each [UnsupportedReason], as a string resource. */
internal fun unsupportedReasonText(reason: UnsupportedReason): Int = when (reason) {
    UnsupportedReason.NO_STRONGBOX -> R.string.unsupported_no_strongbox
    UnsupportedReason.NO_SCREEN_LOCK -> R.string.unsupported_no_screen_lock
    UnsupportedReason.KEY_REFUSED -> R.string.unsupported_key_refused
    UnsupportedReason.DAMAGED_VAULT -> R.string.unsupported_damaged_vault
    UnsupportedReason.CLEANUP_FAILED -> R.string.unsupported_cleanup_failed
    UnsupportedReason.VAULT_UNCHECKED -> R.string.unsupported_vault_unchecked
}

/** The title and the action of a state its screen tries again, as string resources; null for the others. */
internal fun retryLabels(reason: UnsupportedReason): Pair<Int, Int>? = when (reason) {
    UnsupportedReason.CLEANUP_FAILED -> R.string.cleanup_incomplete_title to R.string.retry_cleanup
    UnsupportedReason.VAULT_UNCHECKED -> R.string.vault_unchecked_title to R.string.retry
    else -> null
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
    private val onAbout: () -> Unit,
) : Screen(Route.UNSUPPORTED) {
    private val resumes = ResumeAfterPause()
    private val scope = screenScope()
    private var cancelConfirmation: (() -> Unit)? = null

    override fun createView(context: Context): View {
        val text = context.getString(unsupportedReasonText(reason))
        val retry = retryLabels(reason)
        val title = retry?.first ?: when (reason) {
            // Without a screen lock the device can run Permafrost once one is set: the title says so
            UnsupportedReason.NO_SCREEN_LOCK -> R.string.no_screen_lock_title
            UnsupportedReason.DAMAGED_VAULT -> R.string.cannot_read_vault_title
            else -> R.string.unsupported_title
        }
        val page = messagePage(context, context.getString(title), text, onAbout)
        val message = page.findViewById<TextView>(R.id.message_text)
        val button = page.findViewById<Button>(R.id.auth_button)
        if (retry != null) {
            button.setText(retry.second)
            button.setOnClickListener {
                button.isEnabled = false
                scope.launch {
                    val status = withContext(Dispatch.background) { AppVault.get(context).recover() }
                    if (status == Vault.Status.Unsupported(reason)) button.isEnabled = true else onResumed()
                }
            }
        } else if (reason == UnsupportedReason.DAMAGED_VAULT) {
            startOver(context, message, text, button, page.findViewById(R.id.auth_erase))
        } else {
            button.visibility = View.GONE
        }
        return page
    }

    /** [button] asks first. It then says Cancel, in the same place, under the one that erases. */
    private fun startOver(context: Context, message: TextView, text: String, button: Button, erase: Button) {
        fun ask(asks: Boolean) {
            message.text = if (asks) context.getString(R.string.start_over_text) else text
            button.setText(if (asks) R.string.cancel else R.string.start_over)
            button.setLook(if (asks) R.style.Widget_Permafrost_Button_Secondary else R.style.Widget_Permafrost_Button_Primary)
            erase.visibility = if (asks) View.VISIBLE else View.GONE
        }
        ask(false)
        cancelConfirmation = { ask(false) }
        button.setOnClickListener { ask(erase.visibility != View.VISIBLE) }
        erase.setText(R.string.erase)
        erase.setOnClickListener {
            button.isEnabled = false
            erase.isEnabled = false
            scope.launch {
                val erased = withContext(Dispatch.background) { AppVault.get(context).startOverDamaged() }
                ask(false)
                if (!erased) message.setText(R.string.erase_vault_failed)
                button.isEnabled = true
                erase.isEnabled = true
                if (erased) onResumed()
            }
        }
    }

    override fun onPause() {
        cancelConfirmation?.invoke()
        resumes.onPause()
    }

    override fun onRemoved() = scope.cancel()

    // Coming back with a screen lock set, say, the reason may be gone
    override fun onResume() {
        if (resumes.onResume()) onResumed()
    }
}

/**
 * The vault's key is gone, whatever vaults existed. "Start over" asks first, then wipes what is left
 * (only if the key is still found lost).
 */
class KeyLostScreen(
    private val dialogs: DialogRegistry,
    private val onStartOver: () -> Unit,
    private val onAbout: () -> Unit,
) : Screen(Route.KEY_LOST) {
    private var confirm: ConfirmDialog? = null

    override fun createView(context: Context): View = messagePage(
        context,
        context.getString(R.string.key_lost_title),
        context.getString(R.string.key_lost_body),
        onAbout,
    ).also { page ->
        page.show(R.id.message_restore, true)
        val startOver = page.findViewById<Button>(R.id.auth_button)
        startOver.setText(R.string.start_over)
        startOver.setOnClickListener {
            if (confirm?.isShowing == true) return@setOnClickListener
            confirm = ConfirmDialog(
                context, dialogs,
                title = context.getString(R.string.start_over_title),
                message = context.getString(R.string.start_over_text),
                action = context.getString(R.string.erase),
            ) {
                // Once: the move to setup follows
                startOver.isEnabled = false
                onStartOver()
            }.also { it.show() }
        }
    }

    override fun onRemoved() {
        confirm = null
    }
}

/** A page that only says something: [title], and [text] under it. */
private fun messagePage(context: Context, title: String, text: String, onAbout: () -> Unit): View =
    authPage(context, R.layout.screen_message, onAbout).also { page ->
        page.findViewById<TextView>(R.id.message_title).text = title
        page.findViewById<TextView>(R.id.message_text).text = text
    }
