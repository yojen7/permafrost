package io.github.yojen7.permafrost.feature.settings

import android.content.Context
import android.view.inputmethod.EditorInfo
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.inputNeedsWarning
import io.github.yojen7.permafrost.feature.wallet.details.FieldDialog

/** Runs [delete] only when [typed] passes [check]. What went wrong, a string; null when the wallet is gone. */
internal suspend fun deleteWallet(
    typed: CharArray,
    check: suspend (CharArray) -> Boolean,
    delete: suspend () -> Boolean,
): Int? = when {
    !check(typed) -> R.string.confirm_password_wrong
    !delete() -> R.string.delete_wallet_failed
    else -> null
}

/**
 * Delete wallet: what it does, the app password and Delete, on one sheet. Only the open vault's
 * password passes ([check]), and only then does [delete] run, which says whether it worked: the
 * sheet goes if it did, and says what went wrong if not.
 *
 * The password is taken out of the field, and the field wiped, when Delete is pressed: a copy for
 * [check], which zeroes it. The field is wiped again as the sheet goes. Until the password has been
 * checked and the wallet deleted, the sheet can't be closed.
 */
internal class DeleteWalletDialog(
    context: Context,
    registry: DialogRegistry,
    private val check: suspend (CharArray) -> Boolean,
    private val delete: suspend () -> Boolean,
) : FieldDialog(context, registry, context.getString(R.string.delete_wallet_password), SecureEditText(context)) {

    private val password = body.input as SecureEditText

    init {
        setTitle(R.string.delete_wallet_title)
        // With the same warning as where the password is typed elsewhere, while the rule says so
        setMessage(listOfNotNull(R.string.delete_wallet_body, R.string.input_environment_warning.takeIf { inputNeedsWarning(context) })
            .joinToString("\n\n", transform = context::getString))
        password.imeOptions = EditorInfo.IME_ACTION_DONE
        setAction(context.getString(R.string.delete_wallet_action), ::confirm, danger = true)
        positive.isEnabled = false
        body.onChange {
            if (password.length() > 0 && !password.wiping) body.error = null
            positive.isEnabled = !body.busy && password.length() > 0
        }
        // Its buttons come up over the row that opens the sheet
        ignoreSecondTap()
    }

    private fun confirm() {
        val typed = password.chars()
        password.wipe()
        if (!KeyDerivation.printable(typed)) {
            typed.fill('\u0000')
            return refused(Vault.PASSWORD_CHARACTERS)
        }
        busy(true)
        scope.launch(onEnd = { typed.fill('\u0000') }) {
            val problem = deleteWallet(typed, check, delete) ?: return@launch dismiss()
            busy(false)
            refused(context.getString(problem))
        }
    }

    private fun refused(problem: String) {
        body.error = problem
        body.focus()
    }

    private fun busy(busy: Boolean) {
        body.busy = busy
        body.error = null
        positive.isEnabled = false
        negative.isEnabled = !busy
        setCancelable(!busy)
    }
}
