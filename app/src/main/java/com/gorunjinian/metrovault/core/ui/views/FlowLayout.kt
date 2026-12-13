package com.gorunjinian.metrovault.core.ui.views

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import com.gorunjinian.metrovault.R

/**
 * Lays its children out in rows, each at its own size, starting a new row where the next child no
 * longer fits: the chips of the seed words.
 */
class FlowLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    ViewGroup(context, attrs) {

    private val gap = resources.getDimensionPixelSize(R.dimen.space_2)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val room = MeasureSpec.makeMeasureSpec(width - paddingLeft - paddingRight, MeasureSpec.AT_MOST)
        for (i in 0 until childCount) getChildAt(i).measure(room, MeasureSpec.UNSPECIFIED)
        setMeasuredDimension(width, resolveSize(place(width) { _, _, _ -> }, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        place(right - left) { child, x, y -> child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight) }
    }

    /** Gives every child its place in a layout [width] wide, and returns the height they take. */
    private fun place(width: Int, put: (View, Int, Int) -> Unit): Int {
        var x = paddingLeft
        var y = paddingTop
        var rowHeight = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            if (x > paddingLeft && x + child.measuredWidth > width - paddingRight) {
                x = paddingLeft
                y += rowHeight + gap
                rowHeight = 0
            }
            put(child, x, y)
            x += child.measuredWidth + gap
            rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
        return y + rowHeight + paddingBottom
    }
}
