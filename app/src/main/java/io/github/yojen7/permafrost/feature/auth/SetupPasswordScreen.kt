package io.github.yojen7.permafrost.feature.auth

import android.app.Activity
import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.showInputWarning
import io.github.yojen7.permafrost.core.ui.views.showError
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.AuthEvent
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.SetupStep
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.SetupUiState
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/**
 * First-time setup: the warning, then the app password and, optionally, a decoy and a duress
 * password. This is the only place the decoy and duress passwords are ever set.
 *
 * The passwords live only in the six fields. They are wiped when the screen leaves the stack, when
 * the app leaves the foreground, and on Back, which returns from the passwords to the warning.
 *
 * @param wiped the last wrong password allowed has just erased everything: the warning says so
 */
class SetupPasswordScreen(
    private val activity: Activity,
    private val onPasswordSet: () -> Unit,
    private val onInterrupted: () -> Unit,
    private val onUnsupported: (UnsupportedReason) -> Unit,
    private val onReroute: () -> Unit,
    private val wiped: Boolean = false,
) : Screen(Route.SETUP_PASSWORD) {

    private val scope = screenScope()
    private val model = AuthViewModel(activity, scope, ::onEvent)
    private var fields = emptyList<SecureEditText>()
    private var inputWarning: View? = null

    private fun onEvent(event: AuthEvent) = when (event) {
        AuthEvent.SetupComplete -> onPasswordSet()
        AuthEvent.SetupInterrupted -> onInterrupted()
        is AuthEvent.Unsupported -> onUnsupported(event.reason)
        AuthEvent.Reroute -> onReroute()
        else -> {}
    }

    override fun createView(context: Context): View {
        val page = authPage(context, R.layout.screen_setup)
        // Its two pages have buttons of their own
        page.show(R.id.auth_footer, false)
        // In the order AuthViewModel.setupPassword takes them. Each has the reveal control: a
        // password mistyped twice the same way here could never be typed again
        fields = listOf(
            R.id.setup_password, R.id.setup_confirm, R.id.setup_decoy, R.id.setup_decoy_confirm,
            R.id.setup_duress, R.id.setup_duress_confirm
        ).map { id ->
            page.findViewById<SecureEditText>(id).apply {
                revealable = true
                onTyped(model::setupTyped)
            }
        }
        val decoy = page.findViewById<Switch>(R.id.setup_use_decoy)
        val duress = page.findViewById<Switch>(R.id.setup_use_duress)
        // A password switched off is not kept
        decoy.setOnCheckedChangeListener { _, on ->
            if (!on) fields.subList(2, 4).forEach { it.wipe() }
            model.setUseDecoy(on)
        }
        duress.setOnCheckedChangeListener { _, on ->
            if (!on) fields.subList(4, 6).forEach { it.wipe() }
            model.setUseDuress(on)
        }
        page.findViewById<View>(R.id.setup_continue).setOnClickListener {
            model.confirmWarning()
            askForCamera()
        }
        val button = page.findViewById<Button>(R.id.setup_button)
        val submit = {
            page.hideKeyboard()
            model.setupPassword(
                fields[0].chars(), fields[1].chars(), fields[2].chars(), fields[3].chars(),
                fields[4].chars(), fields[5].chars()
            )
        }
        button.setOnClickListener { submit() }
        // The keyboard's action on the last field shown sets up, as the button does, which can be
        // under the keyboard then: as the last field of Unlock and of each dialog sends its form.
        // On a confirmation with more fields below it, the action only closes the keyboard
        val confirmations = listOf(fields[1], fields[3], fields[5])
        fun lastShown(): SecureEditText = model.setupState.value.let {
            confirmations[if (it.useDuress) 2 else if (it.useDecoy) 1 else 0]
        }
        for (field in confirmations) {
            field.setOnEditorActionListener { _, _, event ->
                if (field !== lastShown()) return@setOnEditorActionListener false
                // A hardware Enter comes here going down and coming up: once is enough
                if (event == null || event.action == KeyEvent.ACTION_DOWN) submit()
                true
            }
        }

        // The passwords are typed here first: warned of a keyboard that may read them, as on Unlock
        inputWarning = page.findViewById<View>(R.id.setup_input_warning).also { it.showInputWarning() }
        if (wiped) page.findViewById<TextView>(R.id.setup_wiped).apply {
            text = context.getString(R.string.setup_wiped, Vault.MAX_FAILURES)
            visibility = View.VISIBLE
        }
        val header = page.findViewById<View>(R.id.auth_header)
        val warning = page.findViewById<View>(R.id.setup_warning)
        val passwords = page.findViewById<View>(R.id.setup_passwords)
        val decoyFields = page.findViewById<View>(R.id.setup_decoy_fields)
        val duressFields = page.findViewById<View>(R.id.setup_duress_fields)
        val error = page.findViewById<TextView>(R.id.setup_error)
        val progress = page.findViewById<View>(R.id.setup_progress)
        var step: SetupStep? = null
        fun show(state: SetupUiState) {
            val onPasswords = state.step == SetupStep.PASSWORDS
            header.visibility = if (onPasswords) View.GONE else View.VISIBLE
            warning.visibility = if (onPasswords) View.GONE else View.VISIBLE
            passwords.visibility = if (onPasswords) View.VISIBLE else View.GONE
            decoy.isChecked = state.useDecoy
            duress.isChecked = state.useDuress
            decoyFields.visibility = if (state.useDecoy) View.VISIBLE else View.GONE
            duressFields.visibility = if (state.useDuress) View.VISIBLE else View.GONE
            error.showError(state.errorMessage)
            // While setup runs: nothing can be changed, and the button shows the ring
            val idle = !state.isProcessing
            (fields + decoy + duress + button).forEach { it.isEnabled = idle }
            button.text = if (idle) context.getString(R.string.setup_button) else ""
            progress.visibility = if (idle) View.GONE else View.VISIBLE
            if (state.step != step) {
                step = state.step
                backChanged()
            }
        }
        scope.launch { model.setupState.collect(::show) }
        return page
    }

    /**
     * Setup asks for the camera, once the warning is read: no session is open yet, so the system's
     * dialog, which pauses the activity, locks nothing (the scanner never asks). Only while the
     * app is in the foreground, so the dialog never pulls it forward.
     */
    private fun askForCamera() {
        if (model.setupState.value.step == SetupStep.PASSWORDS) activity.askForCamera(model)
    }

    override fun onResume() {
        inputWarning?.showInputWarning()
        askForCamera()
    }

    /** On the passwords, Back is the screen's: it returns to the warning. */
    override val wantsBack: Boolean get() = model.setupState.value.step == SetupStep.PASSWORDS

    override fun onBack(): Boolean {
        if (!wantsBack) return false
        // While setup runs, Back changes nothing here (at a screen lock prompt it is the prompt's)
        if (model.backToWarning()) fields.forEach { it.wipe() }
        return true
    }

    override fun onRemoved() {
        scope.cancel()
        fields = emptyList()
        inputWarning = null
    }
}
