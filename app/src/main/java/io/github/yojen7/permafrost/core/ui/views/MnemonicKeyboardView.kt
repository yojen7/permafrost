package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import java.util.Locale

/**
 * The in-app keyboard for seed words, so that they never pass through the system keyboard: a row
 * of suggestions from the wordlist, the letters and backspace. No text field is involved, and the
 * system keyboard is never asked for.
 *
 * It holds nothing typed. The screen tells it what to offer with [show] and takes the keys through
 * [onLetter], [onBackspace], [onWord] and [onKeep].
 *
 * The whole keyboard is data-sensitive: the platform hands its views and their events only to
 * accessibility services that declare themselves accessibility tools (a screen reader, switch
 * access). Any other enabled service would get a click event for each key, in order, which spells
 * the seed out. To a tool a key says its letter; a suggestion says only its place ("Suggestion 1
 * of 3"), since a suggestion narrows a word down.
 */
class MnemonicKeyboardView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    LinearLayout(context, attrs) {

    var onLetter: (Char) -> Unit = {}
    var onBackspace: () -> Unit = {}

    /** A suggestion was picked. */
    var onWord: (String) -> Unit = {}

    /** The word being changed is to stay as it is. */
    var onKeep: () -> Unit = {}

    private val suggestionRow = LinearLayout(context)
    private val keys = HashMap<Char, View>()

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
        setPadding(space, space, space, space * 3)

        // Room for three, as wide however many there are
        suggestionRow.weightSum = 3f
        addView(suggestionRow, LayoutParams(MATCH_PARENT, keyHeight))
        addView(row { letters("qwertyuiop") })
        addView(row {
            gap(0.5f)
            letters("asdfghjkl")
            gap(0.5f)
        })
        addView(row {
            gap(1.2f)
            letters("zxcvbnm")
            addBackspace()
        })
    }

    /**
     * Offers [suggestions], at most three, and the letters that can be typed [next]. With no
     * suggestion no letter is typed: it says how to start then, or, while word [number] is being
     * changed, offers to keep [old], the caller's array.
     */
    fun show(suggestions: List<String>, next: Set<Char>, old: CharArray?, number: Int) {
        keys.forEach { (letter, key) -> key.isEnabled = letter in next }
        suggestionRow.removeAllViews()
        suggestions.forEachIndexed { index, word ->
            // Each button with the word it shows: no tap can take another
            offer(1f, text(R.string.seed_suggestion, index + 1, suggestions.size), { onWord(word) }) {
                isActivated = index == 0
                show(null, word)
            }
        }
        if (suggestions.isEmpty() && old != null) {
            val (before, after) = context.getString(R.string.seed_keep).split("%1\$s")
            offer(3f, text(R.string.seed_keep_word, number), { onKeep() }) { showBetween(before, old, after) }
        } else if (suggestions.isEmpty()) {
            suggestionRow.addView(TextView(context, null, 0, R.style.TextAppearance_Permafrost_Small).apply {
                setText(R.string.seed_start)
                gravity = Gravity.CENTER
                // Smaller where the row is too low for it, in the largest type
                setAutoSizeTextTypeUniformWithConfiguration(textSize.toInt() / 3, textSize.toInt(), 1, TypedValue.COMPLEX_UNIT_PX)
            }, LayoutParams(0, MATCH_PARENT, 3f))
        }
    }

    private fun text(id: Int, vararg args: Any) = String.format(Locale.US, context.getString(id), *args)

    private fun offer(weight: Float, description: String, onTap: () -> Unit, content: WordView.() -> Unit) =
        suggestionRow.addView(WordView(context, WordView.Look.OFFER).apply {
            content()
            contentDescription = description
            setOnClickListener { tapped(onTap) }
        }, LayoutParams(0, MATCH_PARENT, weight))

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
        keys[letter] = key
        addKey(key, 1f)
    }

    private fun LinearLayout.addBackspace() = addKey(ImageButton(context).apply {
        setImageResource(R.drawable.ic_backspace)
        imageTintList = context.getColorStateList(R.color.text_secondary)
        contentDescription = context.getString(R.string.seed_backspace)
        setOnClickListener { tapped { onBackspace() } }
    }, 1.8f)

    private fun LinearLayout.addKey(view: View, weight: Float) {
        view.setBackgroundResource(R.drawable.bg_key)
        addView(view, LayoutParams(0, keyHeight, weight).apply { setMargins(keyMarginX, keyMarginY, keyMarginX, keyMarginY) })
    }

    private fun LinearLayout.gap(weight: Float) = addView(View(context), LayoutParams(0, 0, weight))
}
