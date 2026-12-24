package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.text.InputFilter
import android.util.AttributeSet
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
import android.widget.LinearLayout
import io.github.yojen7.permafrost.R

/**
 * Where minus ([by] is -1) or plus (1) goes from [from]: the nearest number from 0 to 99 that isn't
 * one of [taken], or null when there is none that way. An empty field (null) stands before 0.
 */
internal fun nextNumber(from: Int?, by: Int, taken: Collection<Int>): Int? =
    generateSequence((from ?: -1) + by) { it + by }.takeWhile { it in 0..99 }.firstOrNull { it !in taken }

/**
 * A number from 0 to 99, between a minus and a plus that go past the numbers [taken] and are off
 * where there is none to go to. It can be typed as well, in [input]: what is typed can then be a
 * taken number, or nothing, and the screen says so.
 */
class Stepper @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    /** Holds the number. In a sheet's theme, for its black fill: a stepper is on a sheet or a card. */
    val input = SecureEditText(ContextThemeWrapper(context, R.style.Theme_Permafrost_Dialog)).apply {
        id = View.generateViewId()
        number = true
        filters = arrayOf(InputFilter.LengthFilter(2))
        imeOptions = EditorInfo.IME_ACTION_DONE
        setTextAppearance(R.style.TextAppearance_Permafrost_Display)
        gravity = Gravity.CENTER
        minHeight = resources.getDimensionPixelSize(R.dimen.button_height)
        // A tap on the number is to type another in its place
        setSelectAllOnFocus(true)
    }
    private val minus = button(R.drawable.ic_minus, R.string.minus, -1)
    private val plus = button(R.drawable.ic_plus, R.string.plus, 1)

    /** The numbers that minus and plus go past. */
    var taken: Collection<Int> = emptyList()
        set(value) {
            field = value
            showLimits()
        }

    init {
        isBaselineAligned = false
        val gap = resources.getDimensionPixelSize(R.dimen.space_3)
        val width = resources.getDimensionPixelSize(R.dimen.stepper_button)
        addView(minus, LayoutParams(width, LayoutParams.MATCH_PARENT))
        addView(input, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(gap, 0, gap, 0) })
        addView(plus, LayoutParams(width, LayoutParams.MATCH_PARENT))
        input.afterTextChanged { showLimits() }
        showLimits()
    }

    private fun button(icon: Int, label: Int, by: Int) = ImageButton(context).apply {
        setImageResource(icon)
        imageTintList = context.getColorStateList(R.color.stepper_icon)
        setBackgroundResource(R.drawable.bg_button_secondary)
        contentDescription = context.getString(label)
        setOnClickListener {
            next(by)?.let {
                input.setText(it.toString())
                input.setSelection(input.length())
            }
        }
    }

    private fun next(by: Int) = nextNumber(input.text.toString().toIntOrNull(), by, taken)

    private fun showLimits() {
        minus.isEnabled = next(-1) != null
        plus.isEnabled = next(1) != null
    }
}
