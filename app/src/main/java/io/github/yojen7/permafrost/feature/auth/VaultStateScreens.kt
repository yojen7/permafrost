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
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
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
) : Screen(Route.UNSUPPORTED) {
    private val resumes = ResumeAfterPause()
    private val scope = screenScope()
    private var cancelConfirmation: (() -> Unit)? = null

    override fun createView(context: Context): View {
        val text = context.getString(unsupportedReasonText(reason))
        retryLabels(reason)?.let { (title, action) ->
            return messagePage(context, context.getString(title), text).also { page ->
                page.findViewById<Button>(R.id.message_retry).apply {
                    setText(action)
                    visibility = View.VISIBLE
                    setOnClickListener {
                        isEnabled = false
                        scope.launch {
                            val status = withContext(Dispatch.background) { AppVault.get(context).recover() }
                            if (status == io.github.yojen7.permafrost.core.storage.Vault.Status.Unsupported(reason)) {
                                page.findViewById<TextView>(R.id.message_text).text = text
                                isEnabled = true
                            } else onResumed()
                        }
                    }
                }
            }
        }
        if (reason != UnsupportedReason.DAMAGED_VAULT) {
            // Without a screen lock the device can run Permafrost once one is set: the title says so
            val title = if (reason == UnsupportedReason.NO_SCREEN_LOCK) R.string.no_screen_lock_title else R.string.unsupported_title
            return messagePage(context, context.getString(title), text)
        }
        val page = messagePage(context, context.getString(R.string.cannot_read_vault_title), text)
        val message = page.findViewById<TextView>(R.id.message_text)
        val action = page.findViewById<Button>(R.id.message_start_over)
        val erase = page.findViewById<Button>(R.id.message_erase)
        action.visibility = View.VISIBLE
        action.setText(R.string.start_over)
        action.setOnClickListener {
            if (erase.visibility == View.VISIBLE) {
                cancelConfirmation?.invoke()
            } else {
                message.setText(R.string.start_over_text)
                action.setText(R.string.cancel)
                erase.visibility = View.VISIBLE
            }
        }
        cancelConfirmation = {
            message.text = text
            action.setText(R.string.start_over)
            erase.visibility = View.GONE
        }
        erase.setOnClickListener {
            action.isEnabled = false
            erase.isEnabled = false
            scope.launch {
                val erased = withContext(Dispatch.background) { AppVault.get(context).startOverDamaged() }
                cancelConfirmation?.invoke()
                if (!erased) message.setText(R.string.erase_vault_failed)
                action.isEnabled = true
                erase.isEnabled = true
                if (erased) onResumed()
            }
        }
        return page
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
) : Screen(Route.KEY_LOST) {
    private var confirm: SecureDialog? = null

    override fun createView(context: Context): View = messagePage(
        context,
        context.getString(R.string.key_lost_title),
        context.getString(R.string.key_lost_body),
    ).also { page ->
        page.findViewById<View>(R.id.message_restore).visibility = View.VISIBLE
        val startOver = page.findViewById<Button>(R.id.message_start_over)
        startOver.setText(R.string.start_over)
        startOver.visibility = View.VISIBLE
        startOver.setOnClickListener {
            if (confirm?.isShowing == true) return@setOnClickListener
            confirm = SecureDialog(context, dialogs).apply {
                setTitle(R.string.start_over_title)
                setMessage(context.getString(R.string.start_over_text))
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
