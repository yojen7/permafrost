package io.github.yojen7.permafrost.core.ui.views

import android.content.Context

/** A plain confirm: [danger] colours the action; [onConfirm] runs after the dialog has gone. */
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
