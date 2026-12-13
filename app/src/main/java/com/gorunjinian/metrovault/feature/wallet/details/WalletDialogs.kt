package com.gorunjinian.metrovault.feature.wallet.details

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.ui.dialogs.DialogField
import com.gorunjinian.metrovault.core.ui.views.DialogRegistry
import com.gorunjinian.metrovault.core.ui.views.SecureDialog
import com.gorunjinian.metrovault.core.ui.views.SecureEditText
import com.gorunjinian.metrovault.core.ui.views.SecureInput
import com.gorunjinian.metrovault.core.ui.views.SecureInputKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** The longest name a wallet takes. */
internal const val MAX_WALLET_NAME_LENGTH = 25

/** The account numbers a wallet takes: 0 to this. */
internal const val MAX_ACCOUNT_NUMBER = 99

/**
 * What "Add" does with what is typed for an account number: the number to add, or what is wrong
 * with it. Only whole numbers from 0 to [MAX_ACCOUNT_NUMBER] that the wallet doesn't have yet.
 */
internal sealed interface AccountNumberAnswer {
    data class Add(val number: Int) : AccountNumberAnswer
    data object OutOfRange : AccountNumberAnswer
    data class Exists(val number: Int) : AccountNumberAnswer
}

internal fun accountNumberAnswer(typed: String, existing: Collection<Int>): AccountNumberAnswer {
    val number = typed.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toIntOrNull()
    return when {
        number == null || number > MAX_ACCOUNT_NUMBER -> AccountNumberAnswer.OutOfRange
        number in existing -> AccountNumberAnswer.Exists(number)
        else -> AccountNumberAnswer.Add(number)
    }
}

/**
 * A dialog with one field and one action, which works on the answer and either closes the dialog
 * or says what went wrong.
 */
internal abstract class FieldDialog(
    context: Context,
    registry: DialogRegistry,
    label: CharSequence,
    input: EditText,
) : SecureDialog(context, registry) {

    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected val body = DialogField(context, label, input)

    init {
        setBody(body)
        setNegative()
        // A tap beside the dialog does nothing: it would throw away what was typed
        setCanceledOnTouchOutside(false)
        window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        input.requestFocus()
    }

    /** Sets the action, which the keyboard's own action runs too. */
    protected fun setAction(label: CharSequence, action: () -> Unit) {
        setPositive(label) { if (positive.isEnabled) action() }
        body.onDone { if (positive.isEnabled) action() }
    }

    override fun onStop() {
        scope.cancel()
        super.onStop()
    }
}

/**
 * Renames the wallet: its name, selected, at most [MAX_WALLET_NAME_LENGTH] characters. Save takes
 * the name trimmed, and nothing while it is blank. [rename] stores it and says whether that worked.
 *
 * A name is no secret, but it can be personal: the keyboard is told not to learn from it, and the
 * field, like every text field (the theme's style), is kept from autofill and the saved state.
 */
internal class RenameWalletDialog(
    context: Context,
    registry: DialogRegistry,
    current: String,
    private val rename: suspend (String) -> Boolean,
    private val onRenamed: () -> Unit,
) : FieldDialog(context, registry, context.getString(R.string.wallet_name), EditText(context)) {

    init {
        setTitle(context.getString(R.string.wallet_rename))
        body.input.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = SecureInput.imeOptions(EditorInfo.IME_ACTION_DONE)
            filters = arrayOf(InputFilter.LengthFilter(MAX_WALLET_NAME_LENGTH))
            setText(current)
            selectAll()
        }
        setAction(context.getString(R.string.wallet_rename_save), ::save)
        body.onChange {
            body.error = null
            positive.isEnabled = body.input.text.isNotBlank()
        }
        positive.isEnabled = body.input.text.isNotBlank()
    }

    private fun save() {
        val name = body.input.text.toString().trim()
        positive.isEnabled = false
        scope.launch {
            if (rename(name)) {
                dismiss()
                onRenamed()
            } else {
                body.error = context.getString(R.string.wallet_rename_failed)
                positive.isEnabled = true
            }
        }
    }
}

/**
 * Adds an account number to the wallet: two digits at most. What is wrong with the number is said
 * under the field ([accountNumberAnswer]); [add] stores a good one and says whether that worked.
 *
 * @param existing the account numbers the wallet has now
 */
internal class AddAccountDialog(
    context: Context,
    registry: DialogRegistry,
    private val existing: () -> Collection<Int>,
    private val add: suspend (Int) -> Boolean,
) : FieldDialog(
    context, registry, context.getString(R.string.accounts_number),
    SecureEditText(context).apply { kind = SecureInputKind.NUMBER }
) {

    init {
        setTitle(context.getString(R.string.accounts_add))
        body.input.imeOptions = EditorInfo.IME_ACTION_DONE
        body.input.filters = arrayOf(InputFilter.LengthFilter(2))
        setAction(context.getString(R.string.accounts_add_action), ::addTyped)
        body.onChange { body.error = null }
    }

    private fun addTyped() {
        when (val answer = accountNumberAnswer(body.input.text.toString(), existing())) {
            AccountNumberAnswer.OutOfRange -> body.error = context.getString(R.string.accounts_number_invalid)
            is AccountNumberAnswer.Exists -> body.error = context.getString(R.string.accounts_exists, answer.number)
            is AccountNumberAnswer.Add -> {
                positive.isEnabled = false
                scope.launch {
                    if (add(answer.number)) {
                        dismiss()
                    } else {
                        body.error = context.getString(R.string.accounts_add_failed)
                        positive.isEnabled = true
                    }
                }
            }
        }
    }
}
