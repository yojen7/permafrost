package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import io.github.yojen7.permafrost.R

/**
 * One seed word on screen: a chip of the word area, a suggestion, or a candidate last word, with
 * an optional number before it ("3 abandon").
 *
 * It is no TextView. It draws the characters it is given and keeps nothing else of them: no text
 * for accessibility tools (they get the content description the screen sets, "Word 3", and never
 * the word), nothing in the saved state, no layout cache. Typed letters are drawn from the
 * caller's own array, which is never copied, so zeroing the array is all a wipe needs.
 */
class WordView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = resources.getDimension(R.dimen.text_body)
    }
    private val primary = context.getColor(R.color.text_primary)
    private val secondary = context.getColor(R.color.text_secondary)
    private val accent = context.getColor(R.color.accent)
    private val gap = resources.getDimension(R.dimen.space_2)
    private val cursorWidth = resources.getDimension(R.dimen.stroke_focus)

    private var number = ""
    private var word: String? = null
    private var letters = NONE
    private var count = 0
    private var cursor = false

    init {
        isSaveEnabled = false
        setAccessibilityDataSensitive(ACCESSIBILITY_DATA_SENSITIVE_YES)
        setBackgroundResource(R.drawable.bg_key)
        val side = resources.getDimensionPixelSize(R.dimen.space_3)
        val ends = resources.getDimensionPixelSize(R.dimen.space_2)
        setPadding(side, ends, side, ends)
    }

    /** Shows [word], a word of the wordlist, after [number] when there is one. */
    fun show(number: Int?, word: String) = show(number, word, NONE, 0, cursor = false)

    /**
     * Shows the first [count] of [letters], the caller's array, after [number]; with [cursor], a
     * bar after them and an outline mark the word as the one being typed.
     */
    fun show(number: Int?, letters: CharArray, count: Int = letters.size, cursor: Boolean = false) =
        show(number, null, letters, count, cursor)

    private fun show(number: Int?, word: String?, letters: CharArray, count: Int, cursor: Boolean) {
        this.number = number?.toString() ?: ""
        this.word = word
        this.letters = letters
        this.count = count
        this.cursor = cursor
        isActivated = cursor
        requestLayout()
        invalidate()
    }

    /** The width in px of the widest chip of this font: a [digits]-digit number and the longest word, 8 letters. */
    fun widest(digits: Int) =
        (paddingLeft + paddingRight + gap + paint.measureText("0".repeat(digits) + "w".repeat(8))).toInt() + 1

    private fun numberWidth() = if (number.isEmpty()) 0f else paint.measureText(number) + gap

    private fun wordWidth() = word?.let { paint.measureText(it) } ?: paint.measureText(letters, 0, count)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val metrics = paint.fontMetrics
        val width = paddingLeft + paddingRight + numberWidth() + wordWidth() + if (cursor) cursorWidth * 2 else 0f
        val height = paddingTop + paddingBottom + (metrics.descent - metrics.ascent)
        setMeasuredDimension(resolveSize(width.toInt() + 1, widthMeasureSpec), resolveSize(height.toInt() + 1, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val metrics = paint.fontMetrics
        val baseline = paddingTop - metrics.ascent
        var x = paddingLeft.toFloat()
        if (number.isNotEmpty()) {
            paint.color = secondary
            canvas.drawText(number, x, baseline, paint)
            x += numberWidth()
        }
        paint.color = primary
        word?.let { canvas.drawText(it, x, baseline, paint) } ?: canvas.drawText(letters, 0, count, x, baseline, paint)
        if (cursor) {
            x += wordWidth() + cursorWidth
            paint.color = accent
            canvas.drawRect(x, baseline + metrics.ascent, x + cursorWidth, baseline + metrics.descent, paint)
        }
    }

    private companion object {
        val NONE = CharArray(0)
    }
}
