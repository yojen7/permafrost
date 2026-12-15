package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.util.AttributeSet
import android.widget.ImageView
import io.github.yojen7.permafrost.R
import kotlin.math.min

/**
 * A QR code (set with `setImageBitmap`): a square as wide as there is room for, up to `qr_max`,
 * on white with square corners, so no edge of the code is cut.
 */
class QrView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    ImageView(context, attrs) {

    init {
        setBackgroundColor(context.getColor(R.color.qr_light))
        scaleType = ScaleType.FIT_XY
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val max = resources.getDimensionPixelSize(R.dimen.qr_max)
        val side = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) max
        else min(MeasureSpec.getSize(widthMeasureSpec), max)
        setMeasuredDimension(side, side)
    }
}
