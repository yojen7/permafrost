package io.github.yojen7.permafrost.feature.wallet.create

import android.view.View
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.ConfirmDialog
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.ChipGrid
import io.github.yojen7.permafrost.core.ui.views.MnemonicKeyboardView
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.ui.views.SegmentedControl
import io.github.yojen7.permafrost.core.ui.views.WordView
import io.github.yojen7.permafrost.core.ui.views.naturalWidth
import io.github.yojen7.permafrost.core.ui.views.scrollIntoSight
import java.util.Locale

/**
 * How long a button that has come into the place of another takes no tap: the second of two quick
 * ones was meant for the other.
 */
internal const val SECOND_TAP_MS = 500L

/**
 * The word area (layout/seed_area.xml), the in-app keyboard and the footer (seed_footer) of a page
 * that takes seed words, in the import wizard, the paper check and Calculate last word: they show
 * [seed], and what is typed goes to it.
 *
 * Each word has a card from the start, and a tap on one goes to it, to type another word in its
 * place. The arrows move the cards only: across or down, card 6 is the sixth word of [seed].
 *
 * The words are secrets. No view here holds one as text: each card is a [WordView], which draws
 * from [seed]'s own arrays and tells accessibility tools only "Word 3". There is no text field and
 * the system keyboard is never asked for. The word area and the keyboard are data-sensitive, so
 * an accessibility service that is not an accessibility tool is told nothing of either.
 *
 * @param page the view that holds the word area, the keyboard and the footer
 */
internal class SeedEntry(page: View, private val seed: SeedWords, private val dialogs: DialogRegistry) {

    private val context = page.context
    private val count: TextView = page.findViewById(R.id.seed_count)
    private val clearAll: View = page.findViewById(R.id.seed_clear_all)
    private val cards: ChipGrid = page.findViewById(R.id.seed_cards)
    private val keyboard: MnemonicKeyboardView = page.findViewById(R.id.seed_keyboard)
    private val footer: View = page.findViewById(R.id.seed_footer)
    private var confirm: SecureDialog? = null

    init {
        cards.most = 2
        cards.columnGap = context.resources.getDimensionPixelSize(R.dimen.space_2)
        page.findViewById<SegmentedControl>(R.id.seed_order).apply {
            setIcons(
                R.drawable.ic_arrow_right to context.getString(R.string.seed_across),
                R.drawable.ic_arrow_down to context.getString(R.string.seed_down),
            )
            onSelect = { cards.down = it == 1 }
        }
        keyboard.onLetter = seed::type
        keyboard.onBackspace = seed::backspace
        keyboard.onWord = seed::add
        keyboard.onKeep = { seed.goTo(seed.words.size) }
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
     * Shows the words as they are now, and the keyboard until they are complete: then the footer
     * takes its place, unless it is over the keyboard all along ([footerStays]).
     */
    fun show(footerStays: Boolean = false) {
        val words = seed.words
        count.text = text(R.string.seed_count, words.size, seed.expected)
        clearAll.visibility = if (words.isEmpty()) View.INVISIBLE else View.VISIBLE
        val small = seed.expected > 12
        cards.rowGap = context.resources.getDimensionPixelSize(if (small) R.dimen.space_1 else R.dimen.word_gap)
        val look = if (small) WordView.Look.SMALL_CARD else WordView.Look.CARD
        cards.cell = WordView(context, look).apply { show(24, WIDEST) }.naturalWidth()
        // New ones each time: nothing drawn of a word outlives it
        cards.removeAllViews()
        for (place in 0 until seed.expected) cards.addView(card(place, look))
        // The page follows the word being typed
        if (!seed.isComplete && (words.isNotEmpty() || seed.typedLength > 0)) cards.getChildAt(current).scrollIntoSight()
        keyboard.show(seed.suggestions(), seed.nextLetters(), seed.changing?.let(words::get), current + 1)
        keyboard.visibility = if (seed.isComplete) View.GONE else View.VISIBLE
        footer.visibility = if (seed.isComplete || footerStays) View.VISIBLE else View.GONE
    }

    /** The place of the word being typed; past the last one when they are complete. */
    private val current get() = seed.changing ?: seed.words.size

    private fun card(place: Int, look: WordView.Look) = WordView(context, look).apply {
        val word = seed.words.getOrNull(place)
        contentDescription = text(R.string.seed_word, place + 1)
        if (place == current) {
            showTyping(place + 1, seed.typed, seed.typedLength, old = word)
        } else {
            if (word != null) show(place + 1, word) else showEmpty(place + 1)
            // Any word, and the place of the next one while another is being changed
            if (place <= seed.words.size) setOnClickListener { seed.goTo(place) }
            if (word != null) action = context.getString(R.string.seed_change)
        }
    }

    private fun text(id: Int, vararg args: Any) = String.format(Locale.US, context.getString(id), *args)

    private companion object {
        /** The widest word of the list in the system's font. */
        const val WIDEST = "mushroom"
    }
}
