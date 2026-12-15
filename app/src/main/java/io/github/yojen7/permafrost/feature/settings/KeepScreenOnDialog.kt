package io.github.yojen7.permafrost.feature.settings

import android.content.Context
import android.view.View
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.util.KeepAwake

/**
 * How long the screen stays on without a touch while the app is unlocked ([KeepAwake.PRESETS]),
 * with the time set now ([current]) marked. A tap on a time hands it to [choose] and closes the
 * dialog; Cancel changes nothing.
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
        val height = context.resources.getDimensionPixelSize(R.dimen.touch_min)
        val start = context.resources.getDimensionPixelSize(R.dimen.space_3)
        val times = RadioGroup(context).apply {
            for (minutes in KeepAwake.PRESETS) {
                addView(RadioButton(context).apply {
                    id = View.generateViewId()
                    text = KeepAwake.label(minutes)
                    setTextAppearance(R.style.TextAppearance_Permafrost_Body)
                    minHeight = height
                    setPaddingRelative(start, 0, 0, 0)
                    isChecked = minutes == current
                    setOnClickListener {
                        choose(minutes)
                        dismiss()
                    }
                }, RadioGroup.LayoutParams(RadioGroup.LayoutParams.MATCH_PARENT, RadioGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        setBody(ScrollView(context).apply { addView(times) })
        setNegative()
    }
}
