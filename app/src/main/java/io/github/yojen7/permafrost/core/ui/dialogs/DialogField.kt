package io.github.yojen7.permafrost.core.ui.dialogs

import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.afterTextChanged
import io.github.yojen7.permafrost.core.ui.views.showMessage

/**
 * The body of a dialog that asks for one thing: [label] over [input], and under it what is wrong
 * with the answer ([error]). While the answer is worked on ([busy]) the ring shows in place of the
 * input.
 */
internal class DialogField(context: Context, label: CharSequence, val input: EditText) : LinearLayout(context) {

    private val errorView = TextView(context).apply {
        setTextAppearance(R.style.TextAppearance_Permafrost_Error)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = GONE
    }
    private val ring = ProgressBar(context).apply { visibility = GONE }

    var error: CharSequence?
        get() = errorView.text
        set(value) {
            errorView.showMessage(value)
        }

    var busy: Boolean = false
        set(value) {
            field = value
            input.visibility = if (value) GONE else VISIBLE
            ring.visibility = if (value) VISIBLE else GONE
        }

    init {
        orientation = VERTICAL
        // As the layouts that hold a secret field: the label and the error with it (F-093)
        if (input is SecureEditText) setAccessibilityDataSensitive(ACCESSIBILITY_DATA_SENSITIVE_YES)
        input.id = View.generateViewId()
        addView(TextView(context).apply {
            text = label
            labelFor = input.id
            setTextAppearance(R.style.TextAppearance_Permafrost_Caption)
            setPadding(0, 0, 0, resources.getDimensionPixelSize(R.dimen.space_1))
        })
        addView(input, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(ring, LayoutParams(LayoutParams.WRAP_CONTENT, resources.getDimensionPixelSize(R.dimen.field_min_height)))
        addView(errorView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.space_2)
        })
    }

    /** Puts the cursor in the field and asks for the keyboard, once the dialog's window has the focus. */
    fun focus() {
        input.requestFocus()
        input.post { input.windowInsetsController?.show(WindowInsets.Type.ime()) }
    }

    /** Calls [changed] after every change to the text. */
    fun onChange(changed: () -> Unit) = input.afterTextChanged { changed() }

    /** Calls [done] for the keyboard's action, and for Enter on a hardware keyboard (once, going down). */
    fun onDone(done: () -> Unit) = input.setOnEditorActionListener { _, _, event ->
        if (event == null || event.action == KeyEvent.ACTION_DOWN) done()
        true
    }
}
