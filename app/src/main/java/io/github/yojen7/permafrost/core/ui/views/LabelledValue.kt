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
 * Its two children at the ends of one line when both fit, else the second under the first: however
 * long they are and whatever the font size, neither squeezes the other.
 */
open class TwoEnds(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {

    /** The least room between the two on one line, in px. */
    var gap = resources.getDimensionPixelSize(R.dimen.space_3)

    /** The second child is under the first even when both fit on one line. */
    protected var stacked = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val fit = !stacked && naturalWidth(0) + gap + naturalWidth(1) <= room
        orientation = if (fit) HORIZONTAL else VERTICAL
        (getChildAt(0).layoutParams as LayoutParams).apply {
            width = if (fit) 0 else WRAP_CONTENT
            weight = if (fit) 1f else 0f
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** How wide the child would be on one line. */
    protected fun naturalWidth(child: Int): Int {
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        return getChildAt(child).run { measure(free, free); measuredWidth }
    }
}

/** A [label] and its [value], on one line when both fit, else the value under the label. The value has [valueStyle]. */
class LabelledValue @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    valueStyle: Int = R.style.TextAppearance_Permafrost_MonoStrong,
) : TwoEnds(context, attrs) {

    val label = TextView(context, null, 0, R.style.TextAppearance_Permafrost_Caption)

    /** Holds the label; a badge can go before it. */
    val start = LinearLayout(context).apply {
        addView(label, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        // Its baseline is that of what comes first in it. It can be set only once there is something
        baselineAlignedChildIndex = 0
    }
    val value = TextView(context, null, 0, valueStyle).apply { gravity = Gravity.END }

    init {
        addView(start, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        // TOP is what lines the value up with the label, by their baselines
        addView(value, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.TOP or Gravity.END })
    }

    /** Puts the value under its label in large type, or at its own size when its line can't hold that. */
    fun setLarge() {
        stacked = true
        value.setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_display))
        (value.layoutParams as LayoutParams).gravity = Gravity.START
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (stacked && naturalWidth(1) > MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight) {
            value.setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_heading))
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
