package io.github.yojen7.permafrost.core.ui.dialogs

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.onDone
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.afterTextChanged
import io.github.yojen7.permafrost.core.ui.views.showFieldError

/**
 * The body of a dialog that asks for one thing: [label], [input], and the [error] under it. While
 * [busy], the ring shows in place of the input.
 */
internal class DialogField(context: Context, label: CharSequence, val input: EditText) : LinearLayout(context) {

    private val errorView = TextView(context, null, 0, R.style.Widget_Permafrost_FieldError)
    private val ring = ProgressBar(context).apply { visibility = GONE }

    var error: CharSequence?
        get() = errorView.text
        set(value) {
            errorView.showFieldError(input, value)
        }

    var busy: Boolean = false
        set(value) {
            field = value
            input.visibility = if (value) GONE else VISIBLE
            ring.visibility = if (value) VISIBLE else GONE
        }

    init {
        orientation = VERTICAL
        // As in the XML layouts around a secret field: the label and the error are sensitive too
        if (input is SecureEditText) setAccessibilityDataSensitive(ACCESSIBILITY_DATA_SENSITIVE_YES)
        input.id = View.generateViewId()
        // It was made with the screen's theme, not the sheet's
        input.background = ContextThemeWrapper(context, R.style.Theme_Permafrost_Dialog).getDrawable(R.drawable.bg_field)
        addView(TextView(context, null, 0, R.style.TextAppearance_Permafrost_Caption).apply {
            text = label
            labelFor = input.id
            setPadding(0, 0, 0, resources.getDimensionPixelSize(R.dimen.label_gap))
        })
        addView(input, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(ring, LayoutParams(LayoutParams.WRAP_CONTENT, resources.getDimensionPixelSize(R.dimen.field_min_height)))
        addView(errorView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** Puts the cursor in the field and asks for the keyboard, once the dialog's window has the focus. */
    fun focus() {
        input.requestFocus()
        input.post { input.windowInsetsController?.show(WindowInsets.Type.ime()) }
    }

    fun onChange(changed: () -> Unit) = input.afterTextChanged { changed() }

    fun onDone(done: () -> Unit) = input.onDone(done)
}
