package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.widget.ImageView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.qr.QRCodeGenerator
import kotlin.math.min

/**
 * A QR code (set with [setModules] or `setImageBitmap`): a square as wide as there is room for, up
 * to `qr_max`, on white with square corners, so no edge of the code is cut.
 */
class QrView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    ImageView(context, attrs) {

    private val darkPaint = Paint().apply {
        color = Color.BLACK
        style = Paint.Style.FILL
        isAntiAlias = false
    }
    private var modules: Array<BooleanArray>? = null

    init {
        setBackgroundColor(context.getColor(R.color.qr_light))
        scaleType = ScaleType.FIT_XY
    }

    /** Draws [modules] directly on the view canvas without allocating a full-size Bitmap. */
    fun setModules(
        modules: Array<BooleanArray>?,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = context.getColor(R.color.qr_light),
    ) {
        this.modules = modules
        darkPaint.color = foregroundColor
        setBackgroundColor(backgroundColor)
        setImageDrawable(null)
        invalidate()
    }

    override fun setImageBitmap(bm: Bitmap?) {
        modules = null
        super.setImageBitmap(bm)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val max = resources.getDimensionPixelSize(R.dimen.qr_max)
        val side = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) max
        else min(MeasureSpec.getSize(widthMeasureSpec), max)
        setMeasuredDimension(side, side)
    }

    override fun onDraw(canvas: Canvas) {
        val grid = modules ?: return super.onDraw(canvas)
        val n = grid.size
        if (n == 0) return
        val side = min(width, height)
        if (side <= 0) return
        val total = n + 2 * QRCodeGenerator.MARGIN
        if (side >= total) {
            // The same scaling as the bitmaps of QRCodeGenerator
            val scale = QRCodeGenerator.Scale(n, side)
            val multiple = scale.multiple
            val pad = scale.padding
            val step = multiple.toFloat()
            for (y in 0 until n) {
                val row = grid[y]
                val top = (pad + y * multiple).toFloat()
                val bottom = top + step
                for (x in 0 until n) {
                    if (row[x]) {
                        val left = (pad + x * multiple).toFloat()
                        canvas.drawRect(left, top, left + step, bottom, darkPaint)
                    }
                }
            }
        } else {
            val step = side.toFloat() / total
            val pad = QRCodeGenerator.MARGIN * step
            for (y in 0 until n) {
                val row = grid[y]
                val top = pad + y * step
                val bottom = top + step
                for (x in 0 until n) {
                    if (row[x]) {
                        val left = pad + x * step
                        canvas.drawRect(left, top, left + step, bottom, darkPaint)
                    }
                }
            }
        }
    }
}
