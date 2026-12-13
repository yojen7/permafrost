package com.gorunjinian.metrovault.feature.auth

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.TextView
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.ui.views.SecureEditText
import com.gorunjinian.metrovault.feature.auth.AuthViewModel.AuthEvent
import com.gorunjinian.metrovault.navigation.Route
import com.gorunjinian.metrovault.navigation.Screen
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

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

        val form = page.findViewById<View>(R.id.unlock_form)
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
