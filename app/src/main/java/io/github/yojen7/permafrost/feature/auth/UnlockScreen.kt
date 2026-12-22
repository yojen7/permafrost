package io.github.yojen7.permafrost.feature.auth

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.views.onDone
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.showInputWarning
import io.github.yojen7.permafrost.core.ui.views.showError
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.AuthEvent
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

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
    private var inputWarning: View? = null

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
        val busy = page.findViewById<View>(R.id.unlock_busy)
        val error = page.findViewById<TextView>(R.id.unlock_error)
        page.findViewById<TextView>(R.id.unlock_warning).text = context.getString(R.string.unlock_warning, Vault.MAX_FAILURES)
        inputWarning = page.findViewById<View>(R.id.unlock_input_warning).also { it.showInputWarning() }
        val recover = page.findViewById<Button>(R.id.unlock_delete).apply {
            setOnClickListener {
                // Cancel takes the place of what was tapped, so a double tap deletes nothing
                if (model.unlockState.value.confirmDelete) model.cancelDamagedWalletDeletion()
                else model.requestDamagedWalletDeletion()
            }
        }
        val confirmDelete = page.findViewById<Button>(R.id.unlock_delete_confirm).apply {
            setOnClickListener { model.deleteDamagedWalletConfirmed() }
        }
        scope.launch {
            model.unlockState.collect { state ->
                form.visibility = if (state.isAuthenticating) View.GONE else View.VISIBLE
                busy.visibility = if (state.isAuthenticating) View.VISIBLE else View.GONE
                error.showError(state.errorMessage)
                password.visibility = if (state.walletDamaged) View.GONE else View.VISIBLE
                page.findViewById<View>(R.id.unlock_button).visibility = if (state.walletDamaged) View.GONE else View.VISIBLE
                recover.visibility = if (state.walletDamaged) View.VISIBLE else View.GONE
                recover.setText(if (state.confirmDelete) R.string.cancel else R.string.delete_wallet)
                confirmDelete.visibility = if (state.confirmDelete) View.VISIBLE else View.GONE
            }
        }
        return page
    }

    /**
     * Asked here, before any session is open: the system's dialog pauses the activity, which would
     * lock an open session (the scanner never asks). Only once the app is in the foreground: a lock
     * by Home brings this screen up in the background, and the dialog must not pull the app forward.
     */
    override fun onResume() {
        inputWarning?.showInputWarning()
        activity.askForCamera(model)
    }

    override fun onPause() = model.closeRecovery()

    override fun onRemoved() {
        model.closeRecovery()
        scope.cancel()
    }
}
