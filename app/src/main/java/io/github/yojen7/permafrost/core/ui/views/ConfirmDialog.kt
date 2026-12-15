package io.github.yojen7.permafrost.core.ui.views

import android.content.Context

/**
 * A plain confirm: a question, what the step does, Cancel and the action. [danger] colours the
 * action for a step that throws something away. [onConfirm] runs after the dialog has gone.
 */
class ConfirmDialog(
    context: Context,
    registry: DialogRegistry,
    title: CharSequence,
    message: CharSequence,
    action: CharSequence,
    danger: Boolean = false,
    onConfirm: () -> Unit,
) : SecureDialog(context, registry) {
    init {
        setTitle(title)
        setMessage(message)
        setNegative()
        setPositive(action, danger) {
            dismiss()
            onConfirm()
        }
    }
}
