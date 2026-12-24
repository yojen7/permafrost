package io.github.yojen7.permafrost.feature.settings

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.afterTextChanged
import io.github.yojen7.permafrost.core.ui.views.focusWithKeyboard
import io.github.yojen7.permafrost.core.ui.views.onDone
import io.github.yojen7.permafrost.core.ui.views.showError
import io.github.yojen7.permafrost.core.ui.views.showFieldError
import io.github.yojen7.permafrost.core.ui.views.showInputWarning
import io.github.yojen7.permafrost.core.ui.views.showMessage
import io.github.yojen7.permafrost.feature.auth.MIN_PASSWORD_LENGTH
import io.github.yojen7.permafrost.feature.auth.hideKeyboard
import io.github.yojen7.permafrost.feature.auth.screenScope
import io.github.yojen7.permafrost.feature.wallet.details.page
import io.github.yojen7.permafrost.feature.wallet.details.scrolling
import io.github.yojen7.permafrost.feature.wallet.details.topBar
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

internal enum class PasswordField { CURRENT, NEW, AGAIN }

/**
 * What is wrong with a password change, and the fields it is [about]: the message is under the last
 * of them, and goes as soon as one of them changes. A reason that is about no field (the screen
 * lock prompt was cancelled, say) names all three, since any change starts another try.
 */
internal data class ChangePasswordError(val message: String, val about: Set<PasswordField>)

/** What a password change tells the user, by result; null when it worked. */
fun changePasswordMessage(result: ChangeResult): String? = when (result) {
    ChangeResult.Changed -> null
    ChangeResult.WrongPassword -> "Wrong current password."
    ChangeResult.Unavailable -> Vault.PASSWORD_UNAVAILABLE
    ChangeResult.Cancelled -> "The screen lock was cancelled, so the password wasn't changed."
    ChangeResult.LockedOut -> "Too many wrong screen lock attempts. Wait until the screen lock lets you try again."
    ChangeResult.Failed -> "The password wasn't changed, and nothing else was. Try again."
}

/** What is wrong with the new password as typed twice, checked before anything is asked of the vault. */
internal fun newPasswordError(new: CharArray, again: CharArray): ChangePasswordError? {
    val badNew = !KeyDerivation.printable(new)
    val badAgain = !KeyDerivation.printable(again)
    if (badNew || badAgain) {
        val about = buildSet {
            if (badNew) add(PasswordField.NEW)
            if (badAgain) add(PasswordField.AGAIN)
        }
        return ChangePasswordError(Vault.PASSWORD_CHARACTERS, about)
    }
    return when {
        new.size < MIN_PASSWORD_LENGTH ->
            ChangePasswordError("New password must be at least $MIN_PASSWORD_LENGTH characters", setOf(PasswordField.NEW))
        !new.contentEquals(again) ->
            ChangePasswordError("The two new passwords don't match.", setOf(PasswordField.NEW, PasswordField.AGAIN))
        else -> null
    }
}

/** What is wrong with any of the three typed passwords, checked before anything is asked of the vault. */
internal fun changePasswordInputError(old: CharArray, new: CharArray, again: CharArray): ChangePasswordError? =
    if (!KeyDerivation.printable(old)) {
        ChangePasswordError(Vault.PASSWORD_CHARACTERS, setOf(PasswordField.CURRENT))
    } else {
        newPasswordError(new, again)
    }

/** The vault's answer to a change as an error; null when it worked. */
internal fun changePasswordError(result: ChangeResult): ChangePasswordError? {
    val message = changePasswordMessage(result) ?: return null
    val about = when (result) {
        ChangeResult.WrongPassword -> setOf(PasswordField.CURRENT)
        ChangeResult.Unavailable -> setOf(PasswordField.NEW, PasswordField.AGAIN)
        else -> PasswordField.entries.toSet()
    }
    return ChangePasswordError(message, about)
}

/**
 * One change of the password at a time, apart from the page that asks for it. [change] checks the
 * current password and asks for the screen lock; it can't be taken back, so while it runs ([busy])
 * nothing begins another.
 *
 * The passwords are copied out of the page as CharArrays, and no String is made of any. The two new
 * ones are compared as such, and the current and the new one go to [change]; every copy is zeroed,
 * however the change ends.
 *
 * @param show called when [busy] or what is wrong has changed
 * @param changed the password is another now
 */
internal class PasswordChange(
    private val scope: Scope,
    private val change: suspend (old: CharArray, new: CharArray) -> ChangeResult,
    private val show: (ChangePasswordError?) -> Unit,
    private val changed: () -> Unit,
) {
    var busy = false
        private set

    /** [typed] gives a copy of what is in a field. */
    fun submit(typed: (PasswordField) -> CharArray) {
        if (busy) return
        val old = typed(PasswordField.CURRENT)
        val new = typed(PasswordField.NEW)
        val again = typed(PasswordField.AGAIN)
        val refused = changePasswordInputError(old, new, again)
        again.fill('\u0000')
        if (refused != null) {
            old.fill('\u0000')
            new.fill('\u0000')
            show(refused)
            return
        }
        busy = true
        show(null)
        scope.launch(onEnd = {
            old.fill('\u0000')
            new.fill('\u0000')
        }) {
            val failed = changePasswordError(change(old, new))
            busy = false
            if (failed == null) changed() else show(failed)
        }
    }
}

/**
 * Changes the password that opens the vault now open, whichever vault that is. Each field has the
 * reveal control: a new password mistyped twice the same way could never be typed again.
 *
 * While [change] runs ([PasswordChange]) the ring is in the fields' place, and the page can't be
 * left. A refusal keeps what was typed. The fields are wiped as the page goes, however it goes.
 */
class ChangePasswordScreen(
    change: suspend (old: CharArray, new: CharArray) -> ChangeResult,
    private val onBack: () -> Unit,
) : Screen(Route.CHANGE_PASSWORD) {

    private val scope = screenScope()
    private val work = PasswordChange(scope, change, ::show, ::changed)
    private lateinit var body: View
    private lateinit var fields: Map<PasswordField, SecureEditText>
    private lateinit var button: Button
    private var error: ChangePasswordError? = null

    override fun createView(context: Context): View {
        body = LayoutInflater.from(context).inflate(R.layout.screen_change_password, null)
        // Leaving the app ends the session, and this screen with it, so it is read once
        body.findViewById<View>(R.id.change_input_warning).showInputWarning()
        fields = mapOf(
            PasswordField.CURRENT to body.findViewById(R.id.change_current),
            PasswordField.NEW to body.findViewById(R.id.change_new),
            PasswordField.AGAIN to body.findViewById(R.id.change_again),
        )
        for ((which, field) in fields) {
            field.revealable = true
            field.afterTextChanged { if (!field.wiping && error?.about?.contains(which) == true) say(null) }
        }
        fields.getValue(PasswordField.AGAIN).onDone(::submit)
        button = Button(context).apply {
            setText(R.string.change_password)
            setOnClickListener { submit() }
        }
        val bar = topBar(context, context.getString(R.string.change_password)) { if (!work.busy) onBack.invoke() }
        return page(context, bar, scrolling(body), button)
    }

    override fun onShow() = fields.getValue(PasswordField.CURRENT).focusWithKeyboard()

    private fun submit() = work.submit { fields.getValue(it).chars() }

    private fun show(error: ChangePasswordError?) {
        // The keyboard goes before the vault asks for the screen lock, as on Setup and Unlock. Left up,
        // it hides only once the system's prompt has the input, and its Back callback in this app is
        // never taken away (the input method's request reaches the prompt's process instead): it would
        // stay above the app's own, and Back would do nothing
        if (work.busy) body.hideKeyboard()
        val ring = body.findViewById<View>(R.id.change_busy)
        val answered = !work.busy && ring.visibility == View.VISIBLE
        ring.visibility = if (work.busy) View.VISIBLE else View.GONE
        body.findViewById<View>(R.id.change_form).visibility = if (work.busy) View.GONE else View.VISIBLE
        button.isEnabled = !work.busy
        say(error)
        // The cursor back in the field to fix, with the keyboard
        if (answered && error != null) fields.getValue(error.about.first()).focusWithKeyboard()
    }

    private fun say(error: ChangePasswordError?) {
        this.error = error
        // An error about all three fields is about none of them in particular
        val field = error?.about?.takeIf { it.size < fields.size }?.let { fields.getValue(it.max()) }
        fields.values.forEach { it.isActivated = false }
        val problem = body.findViewById<TextView>(R.id.change_problem)
        if (field == null) {
            problem.showMessage(null)
        } else {
            val form = problem.parent as ViewGroup
            form.removeView(problem)
            form.addView(problem, form.indexOfChild(field) + 1)
            problem.showFieldError(field, error.message)
        }
        body.findViewById<TextView>(R.id.change_error).showError(error?.message.takeIf { field == null })
    }

    private fun changed() {
        onBack.invoke()
        Toast.makeText(body.context, R.string.password_changed, Toast.LENGTH_SHORT).show()
    }

    /** While the change runs, Back does nothing. */
    override fun onBack(): Boolean = work.busy

    override fun onRemoved() = scope.cancel()
}
