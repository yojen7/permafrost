package io.github.yojen7.permafrost.core.ui.views

import android.content.Context

/** A question before a step, its action in the danger colour when that destroys something; [onConfirm] runs after the dialog has gone. */
class ConfirmDialog(
    context: Context,
    registry: DialogRegistry,
    title: CharSequence,
    message: CharSequence,
    action: CharSequence,
    danger: Boolean = true,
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
