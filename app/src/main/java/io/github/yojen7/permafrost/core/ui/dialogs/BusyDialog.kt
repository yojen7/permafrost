package io.github.yojen7.permafrost.core.ui.dialogs

import android.content.Context
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog

/**
 * Says what is being waited for ([text], "Opening wallet…"), next to the ring. The user can't
 * close it: whoever showed it dismisses it when the work is done, and the session gate does when
 * the session ends first.
 */
class BusyDialog(context: Context, registry: DialogRegistry, text: CharSequence) : SecureDialog(context, registry) {
    init {
        setCancelable(false)
        val body = layoutInflater.inflate(R.layout.dialog_busy, null)
        body.findViewById<TextView>(R.id.busy_text).text = text
        setBody(body)
    }
}
