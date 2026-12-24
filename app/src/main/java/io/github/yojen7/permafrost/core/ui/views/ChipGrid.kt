package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/** How wide the view would like to be, in px. */
internal fun View.naturalWidth(): Int {
    measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    return measuredWidth
}

/** How many columns of [cell] px, [gap] px apart, fit in [width] px: at least 1, and [most] at the most. */
internal fun gridColumns(width: Int, cell: Int, gap: Int, most: Int) = ((width + gap) / (cell + gap)).coerceIn(1, most)

/** The width of each of [columns] columns that share [width] px, with [gap] px between them. */
internal fun gridColumnWidth(width: Int, columns: Int, gap: Int) = (width - gap * (columns - 1)) / columns

/** The rows that [count] children take in [columns] columns. */
internal fun gridRows(count: Int, columns: Int) = (count + columns - 1) / columns

/**
 * The row and the column of child [index], of [count] in [columns] columns: one row after the other,
 * or, numbered [down], one column after the other.
 */
internal fun gridPlace(index: Int, count: Int, columns: Int, down: Boolean): Pair<Int, Int> =
    if (down) gridRows(count, columns).let { index % it to index / it } else index / columns to index % columns

/**
 * Lays its children out in a grid of equal columns: the cards of the seed words, and the last words
 * there can be. The columns are as many as fit the width at [cell], up to [most]; with a larger
 * font fewer fit, and one column at the least.
 */
class ChipGrid @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    ViewGroup(context, attrs) {

    /** The most columns there may be, and the room between them and between the rows, in px. */
    var most = 1
    var columnGap = 0
    var rowGap = 0

    /** The width in px of the widest child there can be; null for that of the widest there is. */
    var cell: Int? = null

    /** Where each child goes: across, or down the columns. Their order is the same. */
    var down = false
        set(value) {
            field = value
            requestLayout()
        }

    /** Called for each child as it gets its place, with its row. */
    var onPlaced: (View, Int) -> Unit = { _, _ -> }

    private var columns = 1
    private var columnWidth = 0
    private var rowHeight = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val cell = cell ?: (0 until childCount).maxOfOrNull { getChildAt(it).naturalWidth() } ?: 0
        columns = gridColumns(width, cell, columnGap, most)
        columnWidth = gridColumnWidth(width, columns, columnGap)
        rowHeight = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            child.measure(MeasureSpec.makeMeasureSpec(columnWidth, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
            rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
        val rows = gridRows(childCount, columns)
        setMeasuredDimension(width, resolveSize(maxOf(0, rows * (rowHeight + rowGap) - rowGap), heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        for (i in 0 until childCount) {
            val (row, column) = gridPlace(i, childCount, columns, down)
            val x = column * (columnWidth + columnGap)
            val y = row * (rowHeight + rowGap)
            getChildAt(i).layout(x, y, x + columnWidth, y + rowHeight)
            onPlaced(getChildAt(i), row)
        }
    }
}
