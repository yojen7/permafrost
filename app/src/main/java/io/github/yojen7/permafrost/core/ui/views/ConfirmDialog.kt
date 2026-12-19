package io.github.yojen7.permafrost.core.ui.views

import android.content.Context

/** A confirm of a destructive step, its action in the danger colour; [onConfirm] runs after the dialog has gone. */
class ConfirmDialog(
    context: Context,
    registry: DialogRegistry,
    title: CharSequence,
    message: CharSequence,
    action: CharSequence,
    onConfirm: () -> Unit,
) : SecureDialog(context, registry) {
    init {
        setTitle(title)
        setMessage(message)
        setNegative()
        setPositive(action, danger = true) {
            dismiss()
            onConfirm()
        }
    }
}
