package io.github.yojen7.permafrost.feature.auth

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.views.onDone
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.setLook
import io.github.yojen7.permafrost.core.ui.views.showError
import io.github.yojen7.permafrost.core.ui.views.showFieldError
import io.github.yojen7.permafrost.core.ui.views.showInputWarning
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.AuthEvent
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/**
 * Unlock: the app password, then the system's screen lock prompt. The password is taken out of the
 * field, and the field wiped, the moment the user acts; what is typed and not sent is wiped when
 * the app leaves the foreground, or About covers the screen.
 */
class UnlockScreen(
    private val activity: Activity,
    private val onUnlockSuccess: () -> Unit,
    private val onDataWiped: () -> Unit,
    private val onKeyLost: () -> Unit,
    private val onReroute: () -> Unit,
    private val onAbout: () -> Unit,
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
        val page = authPage(context, R.layout.screen_unlock, onAbout)
        val password = page.findViewById<SecureEditText>(R.id.unlock_password)
        val unlock = {
            page.hideKeyboard()
            val typed = password.chars()
            password.wipe()
            model.unlockWithPassword(typed)
        }
        password.onTyped(model::unlockTyped)
        password.onDone(unlock)
        page.findViewById<TextView>(R.id.unlock_warning).text = context.getString(R.string.unlock_warning, Vault.MAX_FAILURES)
        inputWarning = page.findViewById<View>(R.id.unlock_input_warning).also { it.showInputWarning() }

        // Unlocks; for a damaged wallet, asks before it is deleted, and then takes that back: Cancel
        // is in the place of what was tapped, so a double tap deletes nothing
        val button = page.findViewById<Button>(R.id.auth_button)
        button.setOnClickListener {
            val state = model.unlockState.value
            when {
                state.confirmDelete -> model.cancelDamagedWalletDeletion()
                state.walletDamaged -> model.requestDamagedWalletDeletion()
                else -> unlock()
            }
        }
        val erase = page.findViewById<Button>(R.id.auth_erase)
        erase.setText(R.string.confirm_delete_wallet)
        erase.setOnClickListener { model.deleteDamagedWalletConfirmed() }

        scope.launch {
            model.unlockState.collect { state ->
                page.show(R.id.unlock_form, !state.isAuthenticating)
                page.show(R.id.unlock_busy, state.isAuthenticating)
                page.show(R.id.auth_footer, !state.isAuthenticating)
                page.show(R.id.unlock_typing, !state.walletDamaged)
                page.findViewById<TextView>(R.id.unlock_password_error)
                    .showFieldError(password, state.errorMessage.takeIf { state.aboutPassword })
                page.findViewById<TextView>(R.id.unlock_error).showError(state.errorMessage.takeUnless { state.aboutPassword })
                button.setText(if (state.confirmDelete) R.string.cancel else if (state.walletDamaged) R.string.delete_wallet else R.string.unlock)
                button.setLook(if (state.walletDamaged) R.style.Widget_Permafrost_Button_Secondary else R.style.Widget_Permafrost_Button_Primary)
                page.show(R.id.auth_erase, state.confirmDelete)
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

    override fun onHide() = wipeSecrets()

    override fun onRemoved() {
        model.closeRecovery()
        scope.cancel()
    }
}
