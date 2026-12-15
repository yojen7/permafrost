package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import io.github.yojen7.permafrost.R

/** How many columns of [cell] px, [gap] px apart, fit in [width] px: at least 1. */
internal fun gridColumns(width: Int, cell: Int, gap: Int) = maxOf(1, (width + gap) / (cell + gap))

/** The width of each of [columns] columns that share [width] px, with [gap] px between them. */
internal fun gridColumnWidth(width: Int, columns: Int, gap: Int) = (width - gap * (columns - 1)) / columns

/**
 * Lays its children out in a grid of equal columns, in order, row after row: the chips of the seed
 * words. The columns are as many as fit the width at [cell], the widest chip there can be (not the
 * widest one shown, so the count does not change while words are typed); with a larger font fewer
 * fit, and one column at the least.
 */
class ChipGrid @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    ViewGroup(context, attrs) {

    private val gap = resources.getDimensionPixelSize(R.dimen.space_2)

    /** The width in px of the widest child there can be, read at every measure. */
    var cell: () -> Int = { 0 }

    private var columns = 1
    private var columnWidth = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val room = width - paddingLeft - paddingRight
        columns = gridColumns(room, cell(), gap)
        columnWidth = gridColumnWidth(room, columns, gap)
        var height = 0
        var rowHeight = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            child.measure(MeasureSpec.makeMeasureSpec(columnWidth, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
            rowHeight = maxOf(rowHeight, child.measuredHeight)
            if (i % columns == columns - 1 || i == childCount - 1) {
                height += rowHeight + if (i == childCount - 1) 0 else gap
                rowHeight = 0
            }
        }
        setMeasuredDimension(width, resolveSize(height + paddingTop + paddingBottom, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        var y = paddingTop
        for (start in 0 until childCount step columns) {
            val end = minOf(start + columns, childCount)
            for (i in start until end) {
                val x = paddingLeft + (i - start) * (columnWidth + gap)
                getChildAt(i).layout(x, y, x + columnWidth, y + getChildAt(i).measuredHeight)
            }
            y += (start until end).maxOf { getChildAt(it).measuredHeight } + gap
        }
    }
}
