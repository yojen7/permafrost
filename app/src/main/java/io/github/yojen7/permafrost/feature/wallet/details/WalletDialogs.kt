package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.dialogs.DialogField
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.ui.views.SecureInput
import io.github.yojen7.permafrost.core.ui.views.Stepper
import io.github.yojen7.permafrost.core.ui.views.afterTextChanged
import io.github.yojen7.permafrost.core.ui.views.onDone
import io.github.yojen7.permafrost.core.ui.views.setLook
import io.github.yojen7.permafrost.core.ui.views.showError
import io.github.yojen7.permafrost.core.ui.views.showFieldError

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
    protected fun setAction(label: CharSequence, action: () -> Unit, danger: Boolean = false) {
        setPositive(label, danger) { if (positive.isEnabled) action() }
        body.onDone { if (positive.isEnabled) action() }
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

    // One save at a time, also when the name is edited during it: an earlier one could end last
    private var saving = false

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
            enableSave()
        }
        enableSave()
    }

    private fun enableSave() {
        positive.isEnabled = !saving && body.input.text.isNotBlank()
    }

    private fun save() {
        val name = body.input.text.toString().trim()
        saving = true
        enableSave()
        scope.launch {
            if (rename(name)) {
                dismiss()
                onRenamed()
            } else {
                body.error = context.getString(R.string.wallet_rename_failed)
                saving = false
                enableSave()
            }
        }
    }
}

/** The number "Add account" offers: the first the wallet doesn't have, so that none is skipped; null when it has all. */
internal fun nextAccountNumber(existing: Collection<Int>): Int? = (0..MAX_ACCOUNT_NUMBER).firstOrNull { it !in existing }

/**
 * Adds an account number to the wallet: the next one, or another that minus and plus go to or that is
 * typed. The button names the number it adds. What is wrong with a typed one is said under it
 * ([accountNumberAnswer]); [add] stores a good one and says whether that worked.
 *
 * @param existing the account numbers the wallet has now
 */
internal class AddAccountDialog(
    context: Context,
    registry: DialogRegistry,
    private val existing: () -> Collection<Int>,
    private val add: suspend (Int) -> Boolean,
) : SecureDialog(context, registry) {

    private val stepper = Stepper(getContext())
    private val error = TextView(getContext(), null, 0, R.style.Widget_Permafrost_FieldError)

    init {
        setTitle(context.getString(R.string.accounts_add))
        val body = LinearLayout(getContext()).apply { orientation = LinearLayout.VERTICAL }
        body.addView(stepper)
        body.addView(error)
        body.add(text(getContext(), R.style.TextAppearance_Permafrost_Body, context.getString(R.string.accounts_add_text)), above = R.dimen.space_4)
        setBody(body)
        setNegative()
        setPositive(context.getString(R.string.accounts_add), onClick = ::addNumber)
        // A tap beside the sheet does nothing: it would throw away what was typed
        setCanceledOnTouchOutside(false)
        // No label is drawn: a screen reader says the sheet's title for the number
        findViewById<View>(R.id.dialog_title).labelFor = stepper.input.id
        stepper.taken = existing()
        stepper.input.onDone(::addNumber)
        stepper.input.afterTextChanged {
            error.showFieldError(stepper.input, null)
            val answer = answer()
            positive.text = if (answer is AccountNumberAnswer.Add) context.getString(R.string.accounts_add_number, answer.number)
            else context.getString(R.string.accounts_add)
        }
        nextAccountNumber(existing())?.let { stepper.input.setText(it.toString()) }
        // Its button comes up over the one that opens the sheet
        ignoreSecondTap()
    }

    private fun answer() = accountNumberAnswer(stepper.input.text.toString(), existing())

    private fun addNumber() {
        // The keyboard's action comes here as well, also while a number is being added
        if (!positive.isEnabled) return
        when (val answer = answer()) {
            AccountNumberAnswer.OutOfRange -> error.showFieldError(stepper.input, context.getString(R.string.accounts_number_invalid))
            is AccountNumberAnswer.Exists -> error.showFieldError(stepper.input, context.getString(R.string.accounts_exists, answer.number))
            is AccountNumberAnswer.Add -> {
                positive.isEnabled = false
                scope.launch {
                    if (add(answer.number)) {
                        dismiss()
                    } else {
                        error.showFieldError(stepper.input, context.getString(R.string.accounts_add_failed))
                        positive.isEnabled = true
                    }
                }
            }
        }
    }
}

/**
 * Removes the account [number] once two questions are answered, both in this one sheet. "Keep" is the
 * very button that "Remove" was, so that a second tap on it removes nothing. [remove] takes the account
 * off the wallet and says whether that worked; until then the sheet can't be closed.
 */
internal class RemoveAccountDialog(
    context: Context,
    registry: DialogRegistry,
    private val number: Int,
    private val remove: suspend () -> Boolean,
) : SecureDialog(context, registry) {

    init {
        setTitle(context.getString(R.string.accounts_remove_title, number))
        setMessage(context.getString(R.string.accounts_remove_text, number))
        setNegative()
        setPositive(context.getString(R.string.accounts_remove), danger = true, onClick = ::askAgain)
    }

    private fun askAgain() {
        setTitle(context.getString(R.string.accounts_remove_sure))
        setMessage(context.getString(R.string.accounts_remove_sure_text, number))
        setPositive(context.getString(R.string.accounts_keep, number), onClick = ::dismiss)
        positive.setLook(R.style.Widget_Permafrost_Button_Secondary)
        negative.text = context.getString(R.string.accounts_remove_yes, number)
        negative.setLook(R.style.Widget_Permafrost_Button_DangerOutline)
        negative.setOnClickListener { removeNow() }
        // The sheet grows for the second question. Until its window has followed, a tap on "Keep" is one on "Yes"
        ignoreSecondTap()
    }

    private fun removeNow() {
        busy(true)
        scope.launch {
            if (remove()) return@launch dismiss()
            busy(false)
            setBody(TextView(getContext(), null, 0, R.style.Widget_Permafrost_Error).apply {
                showError(context.getString(R.string.accounts_remove_failed))
            })
        }
    }

    private fun busy(busy: Boolean) {
        positive.isEnabled = !busy
        negative.isEnabled = !busy
        setCancelable(!busy)
    }
}
