package io.github.yojen7.permafrost.feature.wallet.create

import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver.OnGlobalLayoutListener
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.ConfirmDialog
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.ChipGrid
import io.github.yojen7.permafrost.core.ui.views.MnemonicKeyboardView
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.ui.views.WordView
import java.util.Locale

/**
 * The word area (layout/seed_area.xml) and the in-app keyboard of a screen that takes seed words,
 * the import wizard and Calculate last word: they show [seed], and what is typed goes to it.
 *
 * The words are secrets. No view here holds one as text: each chip is a [WordView], which draws
 * from [seed]'s own arrays and tells accessibility tools only "Word 3". There is no text field and
 * the system keyboard is never asked for. The word area and the keyboard are data-sensitive, so
 * an accessibility service that is not an accessibility tool is told nothing of either.
 *
 * @param page the screen's view, holding the word area and the keyboard
 * @param next the button that goes on once the words are complete, which is scrolled into view
 *   then, in the screen's own ScrollView
 */
internal class SeedEntry(page: View, private val seed: SeedWords, private val dialogs: DialogRegistry, private val next: View) {

    private val context = page.context
    private val count: TextView = page.findViewById(R.id.seed_count)
    private val clearAll: View = page.findViewById(R.id.seed_clear_all)
    private val placeholder: View = page.findViewById(R.id.seed_placeholder)
    private val chips: ChipGrid = page.findViewById(R.id.seed_chips)
    private val keyboard: MnemonicKeyboardView = page.findViewById(R.id.seed_keyboard)
    private var confirm: SecureDialog? = null
    private var wasComplete = false

    init {
        // Columns of the widest chip there can be: "24" and 8 letters
        chips.cell = { word(0).widest(2) }
        keyboard.onLetter = seed::type
        keyboard.onBackspace = seed::backspace
        keyboard.onWord = seed::add
        // It throws away what was typed, so it asks first
        clearAll.setOnClickListener {
            if (confirm?.isShowing == true) return@setOnClickListener
            confirm = ConfirmDialog(
                context, dialogs,
                title = context.getString(R.string.seed_clear_title),
                message = context.getString(R.string.seed_clear_text),
                action = context.getString(R.string.seed_clear),
                onConfirm = seed::wipe,
            ).also { it.show() }
        }
    }

    /**
     * Shows the words as they are now. The keyboard is up while words are missing and [typing]
     * (the screen is on its seed step); it goes when they are complete.
     */
    fun show(typing: Boolean = true) {
        val words = seed.words
        val empty = words.isEmpty() && seed.typedLength == 0
        count.text = text(R.string.seed_count, words.size, seed.expected)
        clearAll.visibility = if (words.isEmpty()) View.INVISIBLE else View.VISIBLE
        placeholder.visibility = if (empty) View.VISIBLE else View.GONE
        chips.removeAllViews()
        if (!empty) {
            words.forEachIndexed { index, letters -> chips.addView(word(index).apply { show(index + 1, letters) }) }
            // The word being typed, or the place of the next one
            if (!seed.isComplete) {
                chips.addView(word(words.size).apply { show(words.size + 1, seed.typed, seed.typedLength, cursor = true) })
            }
        }
        keyboard.visibility = if (typing && !seed.isComplete) View.VISIBLE else View.GONE
        keyboard.show(seed.suggestions(), typing = seed.typedLength > 0)
        // The keyboard has gone: once the page has been laid out again, "Next" is on screen
        if (seed.isComplete && !wasComplete) next.viewTreeObserver.addOnGlobalLayoutListener(object : OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                next.viewTreeObserver.removeOnGlobalLayoutListener(this)
                next.requestRectangleOnScreen(Rect(0, 0, next.width, next.height))
            }
        })
        wasComplete = seed.isComplete
    }

    private fun text(id: Int, vararg args: Any) = String.format(Locale.US, context.getString(id), *args)

    // A little tighter at the left than the keyboard's words, for two columns on a phone
    private fun word(index: Int) = WordView(context).apply {
        contentDescription = text(R.string.seed_word, index + 1)
        setPadding(paddingTop, paddingTop, paddingRight, paddingBottom)
    }
}
