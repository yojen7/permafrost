package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import io.github.yojen7.permafrost.R

/**
 * One seed word on screen, in one of the [Look]s: a card of the word area or a possible last word,
 * after its number, or what the keyboard offers.
 *
 * It is no TextView. It draws the characters it is given and keeps nothing else of them: no text
 * for accessibility tools (they get the content description the screen sets, "Word 3", and never
 * the word), nothing in the saved state, no layout cache. Letters are drawn from the caller's own
 * array, which is never copied, so zeroing the array is all a wipe needs.
 */
class WordView(context: Context, private val look: Look) : View(context) {

    /** The sizes of the word and its number, the least height, and the room before them. */
    enum class Look(val word: Int, val number: Int, val height: Int, val start: Int) {
        CARD(R.dimen.text_word, R.dimen.text_word_number, R.dimen.word_card, R.dimen.word_card_start),
        /** One of 24. */
        SMALL_CARD(R.dimen.text_heading, R.dimen.text_word_number, R.dimen.word_card_small, R.dimen.word_card_start),
        /** One of three in a row. */
        LAST_WORD(R.dimen.text_body, R.dimen.text_hint, R.dimen.word_card, R.dimen.space_2),
        /** In the middle of a button of the keyboard's. */
        OFFER(R.dimen.text_body, R.dimen.text_body, R.dimen.touch_min, R.dimen.space_3),
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wordSize = resources.getDimension(look.word)
    private val numberSize = resources.getDimension(look.number)
    private val gap = resources.getDimension(R.dimen.space_2)
    private val cursorWidth = resources.getDimension(R.dimen.stroke_focus)

    private var number = ""
    private var before = ""
    private var word = ""
    private var letters = NONE
    private var count = 0
    private var after = ""
    private var cursor = false
    private var old = NONE
    private var empty = false

    /** What a tap does, for accessibility tools; null for no more than that it can be tapped. */
    var action: CharSequence? = null

    init {
        isSaveEnabled = false
        setAccessibilityDataSensitive(ACCESSIBILITY_DATA_SENSITIVE_YES)
        if (look == Look.OFFER) paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setBackgroundResource(if (look == Look.OFFER) R.drawable.bg_suggestion else R.drawable.bg_key)
        val start = resources.getDimensionPixelSize(look.start)
        // Little room at the end of a card: only the longest words of all come near it
        setPadding(start, 0, if (look == Look.OFFER) start else resources.getDimensionPixelSize(R.dimen.space_1), 0)
    }

    /** Shows [word], a word of the wordlist, after [number] when there is one. */
    fun show(number: Int?, word: String) {
        this.number = number?.toString() ?: ""
        this.word = word
    }

    /** Shows [letters], the caller's array, after [number]. */
    fun show(number: Int, letters: CharArray) {
        this.number = number.toString()
        this.letters = letters
        count = letters.size
    }

    /**
     * Marks the card as the one being typed in: the first [count] of [letters], the caller's array,
     * after [number], and the cursor. With none typed yet, [old] is what the card still holds.
     */
    fun showTyping(number: Int, letters: CharArray, count: Int, old: CharArray?) {
        show(number, letters)
        this.count = count
        this.old = old?.takeIf { count == 0 } ?: NONE
        cursor = true
        isActivated = true
    }

    /** Shows only [number]: the place of a word not typed yet. */
    fun showEmpty(number: Int) {
        this.number = number.toString()
        empty = true
        fill(R.color.chip_empty)
    }

    /** Shows [letters], the caller's array, between [before] and [after]: a text with the word in it is never made. */
    fun showBetween(before: String, letters: CharArray, after: String) {
        this.before = before
        this.letters = letters
        count = letters.size
        this.after = after
    }

    /** Fills the card with [color], a colour resource, in place of its own. */
    fun fill(color: Int) {
        backgroundTintList = ColorStateList.valueOf(context.getColor(color))
    }

    /** Goes along what is shown, from 0 on, and returns where it ends: drawn on [canvas], or only measured without one. */
    private fun line(canvas: Canvas?): Float {
        var x = 0f
        // Each size in the middle of the card's height, which is 0
        fun baseline() = -(paint.ascent() + paint.descent()) / 2
        fun put(text: String) {
            canvas?.drawText(text, x, baseline(), paint)
            x += paint.measureText(text)
        }
        fun put(text: CharArray, count: Int) {
            canvas?.drawText(text, 0, count, x, baseline(), paint)
            x += paint.measureText(text, 0, count)
        }
        if (number.isNotEmpty()) {
            paint.textSize = numberSize
            paint.color = context.getColor(if (empty) R.color.chip_empty_number else R.color.text_secondary)
            // The words line up, whether their number has one digit or two
            val end = maxOf(paint.measureText("00"), paint.measureText(number)) + gap
            put(number)
            x = end
        }
        paint.textSize = wordSize
        paint.color = context.getColor(if (look == Look.OFFER && isActivated) R.color.on_accent else R.color.text_primary)
        put(before)
        put(word)
        put(letters, count)
        put(after)
        if (cursor) {
            paint.color = context.getColor(R.color.accent)
            canvas?.drawRect(x + cursorWidth / 2, baseline() + paint.ascent(), x + cursorWidth * 1.5f, baseline() + paint.descent(), paint)
            x += cursorWidth * 2
        }
        paint.color = context.getColor(R.color.chip_ghost)
        put(old, old.size)
        return x
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = paddingLeft + paddingRight + line(null)
        val height = maxOf(resources.getDimension(look.height), paint.descent() - paint.ascent() + gap)
        setMeasuredDimension(resolveSize(width.toInt() + 1, widthMeasureSpec), resolveSize(height.toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val room = (width - paddingLeft - paddingRight).toFloat()
        val needed = line(null)
        // Smaller when it doesn't fit, as in the largest type: a word cut off could be taken for another
        val scale = minOf(1f, room / needed)
        canvas.save()
        canvas.translate(
            paddingLeft + if (look == Look.OFFER) (room - needed * scale) / 2 else 0f,
            (paddingTop + height - paddingBottom) / 2f,
        )
        canvas.scale(scale, scale)
        line(canvas)
        canvas.restore()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        action?.let { info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, it)) }
    }

    private companion object {
        val NONE = CharArray(0)
    }
}
