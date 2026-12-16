package io.github.yojen7.permafrost.feature.settings

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.crypto.KeyDerivation
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.feature.auth.hideKeyboard
import io.github.yojen7.permafrost.feature.auth.onDone

/** The shortest new password taken. */
internal const val MIN_PASSWORD_LENGTH = 8

/** Always visible, regardless of which passwords were set up or which vault is open. */
internal const val PASSWORD_REUSE_WARNING =
    "Keep your main, decoy and duress passwords different. Reusing one can hide a wallet or erase it on unlock."

/** The three fields of Change password. */
internal enum class PasswordField { CURRENT, NEW, AGAIN }

/**
 * What is wrong with a password change, and the fields it is [about]: the message goes as soon as
 * one of them changes. A reason that is about no field (the screen lock prompt was cancelled, say)
 * names all three, since any change starts another try.
 */
internal data class ChangePasswordError(val message: String, val about: Set<PasswordField>)

/** What a password change tells the user, by result; null when it worked. */
fun changePasswordMessage(result: ChangeResult): String? = when (result) {
    ChangeResult.Changed -> null
    ChangeResult.WrongPassword -> "Current password is incorrect"
    ChangeResult.Unavailable -> Vault.PASSWORD_UNAVAILABLE
    ChangeResult.Cancelled -> "Cancelled. The password was not changed"
    ChangeResult.LockedOut -> "Too many wrong screen lock attempts. Try again later"
    ChangeResult.Failed -> "Password change failed — no data was modified"
}

/** What is wrong with the new password as typed twice, checked before anything is asked of the vault. */
internal fun newPasswordError(new: CharArray, again: CharArray): ChangePasswordError? {
    val badNew = !KeyDerivation.isEncodable(new)
    val badAgain = !KeyDerivation.isEncodable(again)
    if (badNew || badAgain) {
        val about = buildSet {
            if (badNew) add(PasswordField.NEW)
            if (badAgain) add(PasswordField.AGAIN)
        }
        return ChangePasswordError(Vault.PASSWORD_UNENCODABLE, about)
    }
    return when {
        new.size < MIN_PASSWORD_LENGTH ->
            ChangePasswordError("New password must be at least $MIN_PASSWORD_LENGTH characters", setOf(PasswordField.NEW))
        !new.contentEquals(again) ->
            ChangePasswordError("New passwords do not match", setOf(PasswordField.NEW, PasswordField.AGAIN))
        else -> null
    }
}

/** What is wrong with any of the three typed passwords, checked before anything is asked of the vault. */
internal fun changePasswordInputError(old: CharArray, new: CharArray, again: CharArray): ChangePasswordError? =
    if (!KeyDerivation.isEncodable(old)) {
        ChangePasswordError(Vault.PASSWORD_UNENCODABLE, setOf(PasswordField.CURRENT))
    } else {
        newPasswordError(new, again)
    }

/** The vault's answer to a change as an error under the fields; null when it worked. */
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
 * Changes the password that opens the vault now open, whichever vault that is: the current
 * password, the new one, and the new one again, each with the reveal control (a new password
 * mistyped twice the same way could never be typed again).
 *
 * "Change" first checks the new password here ([newPasswordError]); then [change] checks the
 * current one and asks for the device's screen lock. While it runs the ring shows in place of the
 * fields and the dialog can't be closed. A refusal is said under the fields, which keep what was
 * typed, and goes when a field it is about changes; success closes the dialog and says so.
 *
 * The passwords stay in the three fields. "Change" copies them out as CharArrays, compares the
 * two new ones as such, and hands the current and the new one to [change], which zeroes them; the
 * confirmation is zeroed at once. No String is made of any. The fields are wiped as the dialog
 * goes, however it goes ([SecureDialog]).
 */
class ChangePasswordDialog(
    context: Context,
    registry: DialogRegistry,
    private val change: suspend (old: CharArray, new: CharArray) -> ChangeResult,
) : SecureDialog(context, registry) {

    private val scope = Scope(Dispatch.mainImmediate)
    private val body = layoutInflater.inflate(R.layout.dialog_change_password, null)
    private val form: View = body.findViewById(R.id.change_form)
    private val ring: View = body.findViewById(R.id.change_busy)
    private val errorView: TextView = body.findViewById(R.id.change_error)
    private val fields: Map<PasswordField, SecureEditText> = mapOf(
        PasswordField.CURRENT to body.findViewById(R.id.change_current),
        PasswordField.NEW to body.findViewById(R.id.change_new),
        PasswordField.AGAIN to body.findViewById(R.id.change_again),
    )

    private var error: ChangePasswordError? = null
        set(value) {
            field = value
            errorView.text = value?.message
            errorView.visibility = if (value == null) View.GONE else View.VISIBLE
        }
    private var busy = false

    init {
        setTitle(R.string.change_password)
        setMessage(PASSWORD_REUSE_WARNING)
        setBody(ScrollView(context).apply { addView(body) })
        setNegative()
        setPositive(context.getString(R.string.change), onClick = ::submit)
        // A tap beside the dialog does nothing: it would throw away what was typed
        setCanceledOnTouchOutside(false)
        window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        for ((which, field) in fields) {
            field.revealable = true
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable) {
                    if (error?.about?.contains(which) == true) error = null
                }
            })
        }
        fields.getValue(PasswordField.AGAIN).onDone(::submit)
        fields.getValue(PasswordField.CURRENT).requestFocus()
    }

    private fun submit() {
        if (busy) return
        val old = fields.getValue(PasswordField.CURRENT).chars()
        val new = fields.getValue(PasswordField.NEW).chars()
        val again = fields.getValue(PasswordField.AGAIN).chars()
        val refused = changePasswordInputError(old, new, again)
        again.fill('\u0000')
        if (refused != null) {
            old.fill('\u0000')
            new.fill('\u0000')
            error = refused
            return
        }
        scope.launch(onEnd = {
            old.fill('\u0000')
            new.fill('\u0000')
        }) {
            if (busy) return@launch
            // The keyboard goes before the vault asks for the screen lock, as on Setup and Unlock. Left
            // up, it is still the dialog's when the system's prompt takes the input, and hides only
            // then: its Back callback in this app is never taken away (the input method's request
            // reaches the prompt's process instead), and when the dialog closes it lands on the
            // activity's window, above the app's own, so Back does nothing until the top bar's arrow
            body.hideKeyboard()
            busy(true)
            val failed = changePasswordError(change(old, new))
            if (failed == null) {
                dismiss()
                Toast.makeText(context, R.string.password_changed, Toast.LENGTH_SHORT).show()
            } else {
                busy(false)
                error = failed
                // The cursor back in the field to fix, with the keyboard
                val field = fields.getValue(failed.about.first())
                field.requestFocus()
                field.post { field.windowInsetsController?.show(WindowInsets.Type.ime()) }
            }
        }
    }

    private fun busy(busy: Boolean) {
        this.busy = busy
        error = null
        form.visibility = if (busy) View.INVISIBLE else View.VISIBLE
        ring.visibility = if (busy) View.VISIBLE else View.GONE
        positive.isEnabled = !busy
        negative.isEnabled = !busy
        setCancelable(!busy)
    }

    override fun onStop() {
        scope.cancel()
        super.onStop()
    }
}
