package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import java.util.Locale

/**
 * The in-app keyboard for seed words, so that they never pass through the system keyboard: a row
 * of suggestions from the wordlist, the letters, backspace, and a bar that adds the first
 * suggestion; once every word is in, backspace alone. No text field is involved, and the system
 * keyboard is never asked for.
 *
 * It holds nothing typed. The screen tells it what to offer with [show] and takes the keys through
 * [onLetter], [onBackspace] and [onWord].
 *
 * The whole keyboard is data-sensitive: the platform hands its views and their events only to
 * accessibility services that declare themselves accessibility tools (a screen reader, switch
 * access). Any other enabled service would get a click event for each key, in order, which spells
 * the seed out. To a tool a key says its letter; a suggestion says only its place ("Suggestion 1
 * of 8"), since a suggestion narrows a word down.
 */
class MnemonicKeyboardView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    LinearLayout(context, attrs) {

    var onLetter: (Char) -> Unit = {}
    var onBackspace: () -> Unit = {}

    /** A suggestion was picked, or the add-word bar pressed (the first suggestion). */
    var onWord: (String) -> Unit = {}

    private val suggestionRow = LinearLayout(context)
    private val scroller = HorizontalScrollView(context)
    private val noMatch = TextView(context)
    private val add = Button(context, null, 0, R.style.Widget_Permafrost_Button_Secondary)
    private val backspaceAlone = LinearLayout(context)
    private var suggestions = emptyList<String>()

    private val space = resources.getDimensionPixelSize(R.dimen.space_1)
    private val keyHeight = resources.getDimensionPixelSize(R.dimen.key_height)
    private val keyMarginX = resources.getDimensionPixelSize(R.dimen.key_margin_horizontal)
    private val keyMarginY = resources.getDimensionPixelSize(R.dimen.key_margin_vertical)

    init {
        // First, so that every key, made below, takes it from here
        setAccessibilityDataSensitive(ACCESSIBILITY_DATA_SENSITIVE_YES)
        orientation = VERTICAL
        isSaveFromParentEnabled = false
        setBackgroundResource(R.color.surface)
        setPadding(space, space, space, space * 2)

        // The suggestions scroll sideways; their row keeps its height when it is empty
        val margin = resources.getDimensionPixelSize(R.dimen.screen_margin)
        suggestionRow.gravity = Gravity.CENTER_VERTICAL
        suggestionRow.setPadding(space, 0, margin, 0)
        noMatch.setText(R.string.seed_no_match)
        noMatch.setTextAppearance(R.style.TextAppearance_Permafrost_Small)
        noMatch.gravity = Gravity.CENTER
        scroller.apply {
            isHorizontalScrollBarEnabled = false
            addView(suggestionRow, LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        }
        addView(FrameLayout(context).apply {
            addView(scroller)
            addView(noMatch)
        }, LayoutParams(MATCH_PARENT, resources.getDimensionPixelSize(R.dimen.touch_min)))

        addView(row { letters("qwertyuiop") })
        addView(row {
            gap(0.5f)
            letters("asdfghjkl")
            gap(0.5f)
        })
        addView(row {
            gap(1.25f)
            letters("zxcvbnm")
            gap(0.25f)
            addBackspace()
        })

        add.setText(R.string.seed_add_word)
        add.setOnClickListener { tapped { suggestions.firstOrNull()?.let(onWord) } }
        addView(add, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(margin, space, margin, 0) })
        // Where backspace is among the letters: at the end, and as wide
        addView(backspaceAlone.apply {
            gap(8.5f)
            addBackspace()
        })
        show(emptyList(), typing = false, complete = false)
    }

    /**
     * Offers [suggestions] for the letters typed; [typing] says whether any are. Once the words are
     * [complete] there is nothing to type, and only backspace stays.
     */
    fun show(suggestions: List<String>, typing: Boolean, complete: Boolean) {
        for (i in 0 until childCount) getChildAt(i).let { it.visibility = if ((it === backspaceAlone) == complete) VISIBLE else GONE }
        this.suggestions = suggestions
        suggestionRow.removeAllViews()
        // Back to the first, which the add-word bar takes; unlike scrollTo, this also ends a fling
        scroller.smoothScrollTo(0, 0)
        suggestions.forEachIndexed { index, word ->
            val chip = WordView(context).apply {
                show(null, word)
                // The one that the add-word bar takes
                isActivated = index == 0
                contentDescription =
                    String.format(Locale.US, context.getString(R.string.seed_suggestion), index + 1, suggestions.size)
                setOnClickListener { tapped { onWord(word) } }
            }
            suggestionRow.addView(chip, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = space * 2 })
        }
        noMatch.visibility = if (typing && suggestions.isEmpty()) VISIBLE else GONE
        add.isEnabled = suggestions.isNotEmpty()
    }

    private fun tapped(act: () -> Unit) {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        act()
    }

    private fun row(fill: LinearLayout.() -> Unit) = LinearLayout(context).apply(fill)

    private fun LinearLayout.letters(letters: String) = letters.forEach { letter ->
        val key = TextView(context).apply {
            text = letter.uppercase()
            gravity = Gravity.CENTER
            setTextAppearance(R.style.TextAppearance_Permafrost_Key)
            setOnClickListener { tapped { onLetter(letter) } }
        }
        addKey(key, 1f)
    }

    private fun LinearLayout.addBackspace() = addKey(ImageButton(context).apply {
        setImageResource(R.drawable.ic_backspace)
        imageTintList = context.getColorStateList(R.color.text_secondary)
        contentDescription = context.getString(R.string.seed_backspace)
        setOnClickListener { tapped { onBackspace() } }
    }, 1.5f)

    private fun LinearLayout.addKey(view: View, weight: Float) {
        view.setBackgroundResource(R.drawable.bg_key)
        addView(view, LayoutParams(0, keyHeight, weight).apply { setMargins(keyMarginX, keyMarginY, keyMarginX, keyMarginY) })
    }

    private fun LinearLayout.gap(weight: Float) = addView(View(context), LayoutParams(0, 0, weight))
}
