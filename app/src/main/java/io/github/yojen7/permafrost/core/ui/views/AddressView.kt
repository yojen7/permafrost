package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.widget.TextView
import io.github.yojen7.permafrost.R
import kotlin.math.ceil

/**
 * Where an address or a hash is shown: its [size] and the height of its [line]s in sp, how many
 * [groups] of four a row holds at most, and the [gap] between them in dp, or null to spread them
 * over the whole width.
 */
enum class AddressPlace(val size: Float, val line: Float, val groups: Int, val gap: Float? = null) {
    /** The one payment of a review. */
    PAYMENT(20f, 30f, 4),

    /** One of several payments, and the address on Export. */
    PAYMENTS(17f, 27f, 6),

    /** The address that a page is about. */
    PAGE(22f, 32f, 4),

    /** What a refusal is about. */
    REFUSAL(24f, 36f, 4),
    LIST(17f, 27f, 6, gap = 13f),

    /** Less to compare: the wallet's own, and all those in a refusal's full list. In grey. */
    OWN(16f, 25f, 6, gap = 12f),
    HASH(18f, 27f, 4),
}

/**
 * How many groups of four a row of [room] px holds: [most], or two fewer at a time until they fit;
 * [width] measures a row of so many. Never an odd number, so that every second column can have a
 * colour of its own.
 */
internal fun groupsInRow(most: Int, room: Int, width: (Int) -> Float): Int =
    (most downTo 4 step 2).firstOrNull { width(it) <= room } ?: 2

/** An address or a hash in groups of four, every second column of them in another colour ([showAddress]). */
class AddressView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, style: Int = 0) :
    TextView(context, attrs, 0, style) {

    // Null for a text that is no address
    private var place: AddressPlace? = null

    // How wide the space between two groups is, in letters
    private var gapScale = LEAST_GAP

    /**
     * Makes a space as wide as the row wants it. The paint's word spacing would not do: the text is
     * broken into rows without it and drawn with it, which cuts off a row's end.
     */
    private inner class Gap : MetricAffectingSpan() {
        override fun updateMeasureState(paint: TextPaint) {
            paint.textScaleX *= gapScale
        }

        override fun updateDrawState(paint: TextPaint) = updateMeasureState(paint)
    }

    init {
        typeface = Typeface.MONOSPACE
        // Each row as full as it can be, and never a hyphen
        breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
    }

    /** Shows the whole [address] as it looks in [place]. "Unknown", or a script's bytes, is shown as it is. */
    fun showAddress(address: String, place: AddressPlace) {
        val own = place == AddressPlace.OWN
        setTextSize(TypedValue.COMPLEX_UNIT_SP, place.size)
        setLineHeight(TypedValue.COMPLEX_UNIT_SP, place.line)
        setTextColor(context.getColor(if (own) R.color.text_secondary else R.color.text_primary))
        val isAddress = address.length >= 26 && ' ' !in address
        this.place = place.takeIf { isAddress }
        text = if (isAddress) grouped(address, context.getColor(if (own) R.color.address_own_alt else R.color.address_alt)) else address
        // Measured again even if it takes the same room: the gaps are made there
        requestLayout()
    }

    private fun grouped(address: String, alternate: Int) = SpannableStringBuilder().also { shown ->
        address.chunked(4).forEachIndexed { i, group ->
            // Joined in pairs, so that a row never holds an odd number
            if (i > 0) shown.append(if (i % 2 == 0) " " else "\u00A0", Gap(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (i % 2 == 0) shown.append(group)
            else shown.append(group, ForegroundColorSpan(alternate), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** How wide a row of [groups] is with gaps of [scale]: measured as the text is laid out, which rounds the letters' widths. */
    private fun rowWidth(groups: Int, scale: Float): Float {
        gapScale = scale
        return Layout.getDesiredWidth(text, 0, groups * 5 - 1, paint)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val place = place
        if (place == null || MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
        val sides = paddingLeft + paddingRight
        // One px stays free, so that no rounding pushes the last group off its row
        val room = MeasureSpec.getSize(widthMeasureSpec) - sides - 1
        val laidOut = gapScale
        val groups = groupsInRow(place.groups, room) { rowWidth(it, LEAST_GAP) }
        val letter = paint.measureText("0")
        var scale = LEAST_GAP + (room - rowWidth(groups, LEAST_GAP)) / (groups - 1) / letter
        if (place.gap != null) scale = minOf(scale, place.gap * resources.displayMetrics.density / letter)
        // A gap is rounded too
        while (scale > LEAST_GAP && rowWidth(groups, scale) > room) scale -= 1 / letter
        val row = rowWidth(groups, maxOf(scale, LEAST_GAP))
        // The text is laid out again when its gaps have changed
        if (gapScale != laidOut) text = text
        super.onMeasure(MeasureSpec.makeMeasureSpec(minOf(ceil(row).toInt(), room) + 1 + sides, MeasureSpec.EXACTLY), heightMeasureSpec)
    }

    private companion object {
        /** The least gap between two groups, in letters. */
        const val LEAST_GAP = 0.6f
    }
}
