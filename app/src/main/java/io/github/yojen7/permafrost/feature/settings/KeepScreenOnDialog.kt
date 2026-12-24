package io.github.yojen7.permafrost.feature.settings

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.CheckedTextView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.util.KeepAwake

/**
 * How long the screen stays on without a touch while the app is unlocked ([KeepAwake.PRESETS]),
 * with the time set now ([current]) in blue, with a tick. A tap on a time hands it to [choose] and
 * closes the sheet; Back, or a tap beside the sheet, changes nothing.
 */
class KeepScreenOnDialog(
    context: Context,
    registry: DialogRegistry,
    current: Int,
    choose: (minutes: Int) -> Unit,
) : SecureDialog(context, registry) {
    init {
        setTitle(R.string.keep_screen_on)
        setMessage(context.getString(R.string.keep_screen_on_body))
        // An explanation, not a question: in small type
        findViewById<TextView>(R.id.dialog_message).apply {
            setTextAppearance(R.style.TextAppearance_Permafrost_Small)
            setLineHeight(TypedValue.COMPLEX_UNIT_SP, 21f)
        }
        val times = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            dividerDrawable = context.getDrawable(R.drawable.divider)
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        val ends = context.resources.getDimensionPixelSize(R.dimen.card_padding)
        for (minutes in KeepAwake.PRESETS) {
            val now = minutes == current
            val style = if (now) R.style.TextAppearance_Permafrost_Value else R.style.TextAppearance_Permafrost_Row
            times.addView(CheckedTextView(context, null, 0, style).apply {
                text = KeepAwake.label(minutes)
                gravity = Gravity.CENTER_VERTICAL
                isChecked = now
                if (now) {
                    setTextColor(context.getColor(R.color.accent))
                    setCheckMarkDrawable(R.drawable.ic_check)
                    checkMarkTintList = textColors
                }
                setBackgroundResource(R.drawable.bg_row)
                setPadding(0, ends, 0, ends)
                setOnClickListener {
                    choose(minutes)
                    dismiss()
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        setBody(times)
        // No button, so no room for one
        (positive.parent as View).visibility = View.GONE
    }
}
