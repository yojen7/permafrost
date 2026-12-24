package io.github.yojen7.permafrost.feature.auth

import android.app.Activity
import android.content.Context
import android.text.SpannableString
import android.text.style.BulletSpan
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.showError
import io.github.yojen7.permafrost.core.ui.views.showFieldError
import io.github.yojen7.permafrost.core.ui.views.showInputWarning
import io.github.yojen7.permafrost.core.ui.views.showMessage
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.AuthEvent
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.SetupStep
import io.github.yojen7.permafrost.feature.auth.AuthViewModel.SetupUiState
import io.github.yojen7.permafrost.feature.wallet.details.add
import io.github.yojen7.permafrost.feature.wallet.details.text
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen
import kotlin.math.roundToInt

/**
 * First-time setup, in three pages: the warning, the app password, then the optional passwords, a
 * decoy and a duress one. This is the only place the decoy and duress passwords are ever set.
 * [AuthViewModel] says which page shows; "Set up", on the last, checks all of them again.
 *
 * The passwords live only in the six fields. They are wiped when the screen leaves the stack, when
 * the app leaves the foreground, and on Back to the warning.
 *
 * @param wiped the last wrong password allowed has just erased everything: the warning says so
 */
class SetupPasswordScreen(
    private val activity: Activity,
    private val onPasswordSet: () -> Unit,
    private val onInterrupted: () -> Unit,
    private val onUnsupported: (UnsupportedReason) -> Unit,
    private val onReroute: () -> Unit,
    private val onAbout: () -> Unit,
    private val wiped: Boolean = false,
) : Screen(Route.SETUP_PASSWORD) {

    private val scope = screenScope()
    private val model = AuthViewModel(activity, scope, ::onEvent)
    private var inputWarning: View? = null

    private fun onEvent(event: AuthEvent) = when (event) {
        AuthEvent.SetupComplete -> onPasswordSet()
        AuthEvent.SetupInterrupted -> onInterrupted()
        is AuthEvent.Unsupported -> onUnsupported(event.reason)
        AuthEvent.Reroute -> onReroute()
        else -> {}
    }

    override fun createView(context: Context): View {
        val page = authPage(context, R.layout.screen_setup, onAbout)
        // In the order AuthViewModel.setupPassword takes them. Each has the reveal control: a
        // password mistyped twice the same way here could never be typed again
        val fields = listOf(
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
        val next = {
            page.hideKeyboard()
            model.setupNext { fields.map { it.chars() } }
            askForCamera()
        }
        val button = page.findViewById<Button>(R.id.auth_button)
        button.setOnClickListener { next() }
        // The keyboard's action on the last field shown goes on, as the button does. On a
        // confirmation with more fields below it, the action only closes the keyboard
        fun lastShown(): SecureEditText? = model.setupState.value.let {
            when {
                it.step == SetupStep.PASSWORD -> fields[1]
                it.useDuress -> fields[5]
                it.useDecoy -> fields[3]
                else -> null
            }
        }
        for (field in listOf(fields[1], fields[3], fields[5])) {
            field.setOnEditorActionListener { _, _, event ->
                if (field !== lastShown()) return@setOnEditorActionListener false
                // A hardware Enter comes here going down and coming up: once is enough
                if (event == null || event.action == KeyEvent.ACTION_DOWN) next()
                true
            }
        }

        // The passwords are typed here first: warned of a keyboard that may read them, as on Unlock
        inputWarning = page.findViewById<View>(R.id.setup_input_warning).also { it.showInputWarning() }
        if (wiped) page.findViewById<TextView>(R.id.setup_wiped).apply {
            text = context.getString(R.string.setup_wiped, Vault.MAX_FAILURES)
            visibility = View.VISIBLE
        }
        val ways = page.findViewById<LinearLayout>(R.id.setup_ways)
        val dp = context.resources.displayMetrics.density
        for (way in listOf(R.string.setup_lost_reset, R.string.setup_lost_screen_lock, R.string.setup_lost_downgrade)) {
            val bullet = BulletSpan((11 * dp).roundToInt(), context.getColor(R.color.accent), (3 * dp).roundToInt())
            val text = SpannableString(context.getString(way)).apply { setSpan(bullet, 0, length, 0) }
            ways.add(text(context, R.style.TextAppearance_Permafrost_Body, text), above = R.dimen.space_2)
        }

        val bar = page.findViewById<TopBar>(R.id.auth_bar)
        bar.onBack = { onBack() }
        bar.labelView.apply {
            background = null
            setPadding(0, 0, 0, 0)
            setTextAppearance(R.style.TextAppearance_Permafrost_Small)
        }
        val note = page.findViewById<TextView>(R.id.auth_note)
        val error = page.findViewById<TextView>(R.id.setup_error)
        // Goes under the field it is about
        val fieldError = TextView(context, null, 0, R.style.Widget_Permafrost_FieldError)
        var step: SetupStep? = null
        fun show(state: SetupUiState) {
            if (state.step != step) {
                step = state.step
                // Left up without a field, it would stay over the page, and take the next Back
                page.hideKeyboard()
                val number = state.step.ordinal
                page.show(R.id.auth_header, number == 0)
                page.show(R.id.setup_warning, number == 0)
                page.show(R.id.auth_bar, number > 0)
                page.show(R.id.setup_passwords, number > 0)
                page.show(R.id.setup_app, number == 1)
                page.show(R.id.setup_extra, number == 2)
                bar.title = context.getString(if (number == 1) R.string.setup_password_title else R.string.setup_extra_title)
                bar.label = context.getString(R.string.setup_page, number)
                val says = listOf(R.string.setup_last_word_note, null, R.string.setup_lock_note)[number]
                note.showMessage(says?.let(context::getString))
                page.findViewById<View>(R.id.auth_scroll).scrollTo(0, 0)
                backChanged()
            }
            decoy.isChecked = state.useDecoy
            duress.isChecked = state.useDuress
            page.show(R.id.setup_decoy_fields, state.useDecoy)
            page.show(R.id.setup_duress_fields, state.useDuress)
            val about = state.error?.field?.let(fields::get)
            fields.forEach { it.isActivated = false }
            (fieldError.parent as? ViewGroup)?.removeView(fieldError)
            if (about != null) {
                (about.parent as LinearLayout).run { addView(fieldError, indexOfChild(about) + 1) }
                fieldError.showFieldError(about, state.error?.message)
            }
            error.showError(state.error?.message.takeIf { about == null })
            // While setup runs: nothing can be changed, and the button shows the ring
            val idle = !state.isProcessing
            (fields + decoy + duress + button).forEach { it.isEnabled = idle }
            val label = listOf(R.string.setup_have_seed, R.string.next, R.string.setup_button)[state.step.ordinal]
            button.text = if (idle) context.getString(label) else ""
            page.show(R.id.auth_progress, !idle)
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
        if (wantsBack) activity.askForCamera(model)
    }

    override fun onResume() {
        inputWarning?.showInputWarning()
        askForCamera()
    }

    /** Every field is wiped next: the app password's page is where to begin again. */
    override fun onPause() = model.setupLeft()

    /** Back is the screen's until the warning: one page at a time. */
    override val wantsBack: Boolean get() = model.setupState.value.step != SetupStep.WARNING

    override fun onBack(): Boolean {
        if (!wantsBack) return false
        // While setup runs, Back changes nothing here (at a screen lock prompt it is the prompt's)
        model.setupBack()
        if (!wantsBack) wipeSecrets()
        return true
    }

    override fun onRemoved() {
        scope.cancel()
        inputWarning = null
    }
}
