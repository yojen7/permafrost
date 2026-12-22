package io.github.yojen7.permafrost.core.ui.dialogs

import android.content.Context
import android.view.inputmethod.EditorInfo
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.inputNeedsWarning

/**
 * The confirm of a step that removes something, in two stages of one dialog, both with Cancel and
 * [action] in red: the question ([title]) with what the step does ([message]), then the app
 * password. Only the open vault's password passes ([check]), and only then does [confirmed] run,
 * which does the step and says whether it worked: the dialog goes if it did, and shows [failure]
 * if not.
 *
 * The password is taken out of the field, and the field wiped, when [action] is pressed again: a
 * copy for [check], which zeroes it. The field is wiped again as the dialog goes ([SecureDialog]).
 * While the password is checked and the step runs, the dialog can't be closed.
 */
class PasswordConfirmDialog(
    context: Context,
    registry: DialogRegistry,
    title: CharSequence,
    message: CharSequence,
    private val action: CharSequence,
    private val failure: CharSequence,
    private val check: suspend (CharArray) -> Boolean,
    private val confirmed: suspend () -> Boolean,
) : SecureDialog(context, registry) {

    private val scope = Scope(Dispatch.mainImmediate)
    private val password = SecureEditText(context).apply { imeOptions = EditorInfo.IME_ACTION_DONE }
    private val body = DialogField(context, context.getString(R.string.password), password)

    init {
        setTitle(title)
        setMessage(message)
        setNegative()
        setPositive(action, danger = true, onClick = ::askPassword)
    }

    private fun askPassword() {
        setTitle(context.getString(R.string.confirm_password_title))
        // The same warning as where the password is typed elsewhere: shown while the rule says so
        setMessage(if (inputNeedsWarning(context)) context.getString(R.string.input_environment_warning) else null)
        setBody(body)
        setPositive(action, danger = true, onClick = ::confirm)
        positive.isEnabled = false
        // A tap beside the dialog does nothing from here on: it would throw away what was typed
        setCanceledOnTouchOutside(false)
        body.onChange {
            if (password.length() > 0 && !password.wiping) body.error = null
            positive.isEnabled = !body.busy && password.length() > 0
        }
        body.onDone(::confirm)
        body.focus()
    }

    private fun confirm() {
        if (body.busy || password.length() == 0) return
        val typed = password.chars()
        password.wipe()
        if (!KeyDerivation.printable(typed)) {
            typed.fill('\u0000')
            body.error = Vault.PASSWORD_CHARACTERS
            body.focus()
            return
        }
        scope.launch(onEnd = { typed.fill('\u0000') }) {
            if (body.busy) return@launch
            busy(true)
            val right = check(typed)
            val done = if (!right) context.getString(R.string.confirm_password_wrong)
            else if (confirmed()) null
            else failure
            if (done == null) {
                dismiss()
            } else {
                busy(false)
                body.error = done
                body.focus()
            }
        }
    }

    private fun busy(busy: Boolean) {
        body.busy = busy
        body.error = null
        positive.isEnabled = false
        negative.isEnabled = !busy
        setCancelable(!busy)
    }

    override fun onStop() {
        scope.cancel()
        super.onStop()
    }
}
