package io.github.yojen7.permafrost.feature.auth

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.AuthEvent
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

internal const val UNLOCK_WARNING = "${Vault.MAX_FAILURES} incorrect unlock attempts erase the vault."

/**
 * Unlock: the app password, then the system's screen lock prompt. The password is taken out of the
 * field, and the field wiped, the moment the user acts; what is typed and not sent is wiped when
 * the app leaves the foreground.
 */
class UnlockScreen(
    private val activity: Activity,
    private val onUnlockSuccess: () -> Unit,
    private val onDataWiped: () -> Unit,
    private val onKeyLost: () -> Unit,
    private val onReroute: () -> Unit,
) : Screen(Route.UNLOCK) {

    private val scope = screenScope()
    private val model = AuthViewModel(activity, scope, ::onEvent)

    private fun onEvent(event: AuthEvent) = when (event) {
        AuthEvent.UnlockSuccess -> onUnlockSuccess()
        AuthEvent.DataWiped -> onDataWiped()
        AuthEvent.KeyLost -> onKeyLost()
        AuthEvent.Reroute -> onReroute()
        else -> {}
    }

    override fun createView(context: Context): View {
        val page = authPage(context, R.layout.screen_unlock)
        val password = page.findViewById<SecureEditText>(R.id.unlock_password)
        val unlock = {
            page.hideKeyboard()
            val typed = password.chars()
            password.wipe()
            model.unlockWithPassword(typed)
        }
        password.onTyped(model::unlockTyped)
        password.onDone(unlock)
        page.findViewById<View>(R.id.unlock_button).setOnClickListener { unlock() }

        val form = page.findViewById<LinearLayout>(R.id.unlock_form)
        form.addView(TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Permafrost_Body)
            text = UNLOCK_WARNING
            setPadding(0, 0, 0, resources.getDimension(R.dimen.space_3).toInt())
        }, 0)
        val busy = page.findViewById<View>(R.id.unlock_busy)
        val error = page.findViewById<TextView>(R.id.unlock_error)
        scope.launch {
            model.unlockState.collect { state ->
                form.visibility = if (state.isAuthenticating) View.GONE else View.VISIBLE
                busy.visibility = if (state.isAuthenticating) View.VISIBLE else View.GONE
                error.showMessage(state.errorMessage)
            }
        }
        return page
    }

    /**
     * Asked here, before any session is open: the system's dialog pauses the activity, which would
     * lock an open session (the scanner never asks). Only once the app is in the foreground: a lock
     * by Home brings this screen up in the background, and the dialog must not pull the app forward.
     */
    override fun onResume() = activity.askForCamera(model)

    override fun onRemoved() = scope.cancel()
}
