package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R

/**
 * A [label] and its [value], on one line when both fit, else the value under the label: however
 * long they are and whatever the font size, neither squeezes the other.
 */
class LabelledValue @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    LinearLayout(context, attrs) {

    val label = TextView(context).apply { setTextAppearance(R.style.TextAppearance_Permafrost_Caption) }
    val value = TextView(context).apply {
        setTextAppearance(R.style.TextAppearance_Permafrost_MonoStrong)
        gravity = Gravity.END
    }
    private val gap = resources.getDimensionPixelSize(R.dimen.space_3)
    private var large = false

    init {
        addView(label, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = gap })
        addView(value, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, 1f).apply { gravity = Gravity.END })
    }

    /** Puts the value under its label in large type, or at its own size when its line can't hold that. */
    fun setLarge() {
        large = true
        value.setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_display))
        (value.layoutParams as LayoutParams).gravity = Gravity.START
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        label.measure(free, free)
        value.measure(free, free)
        if (large && value.measuredWidth > room) {
            value.setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_heading))
        }
        val fit = label.measuredWidth + gap + value.measuredWidth <= room
        orientation = if (fit && !large) HORIZONTAL else VERTICAL
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
