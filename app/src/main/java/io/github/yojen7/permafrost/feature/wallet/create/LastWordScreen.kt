package io.github.yojen7.permafrost.feature.wallet.create

import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.ChipGrid
import io.github.yojen7.permafrost.core.ui.views.SegmentedControl
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.WordView
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
import io.github.yojen7.permafrost.feature.auth.screenScope
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen
import java.util.Locale

/**
 * Calculate last word: the first 11 or 23 words of a seed, typed on the in-app keyboard
 * ([SeedEntry]), and every word that can end it ([Bip39Seed.lastWords]: 128 of them, or 8).
 *
 * The words typed and the candidates are secrets like any seed word. The words are in [seed],
 * zeroed when the screen leaves the stack; a candidate is a [WordView], which tells accessibility
 * tools only its place ("Last word 1 of 128"). A change of the words takes the candidates down.
 */
class LastWordScreen(
    private val dialogs: DialogRegistry,
    private val onBack: () -> Unit,
) : Screen(Route.COMPLETE_MNEMONIC) {

    private val scope = screenScope()
    private val seed = SeedWords(11, ::wordsChanged)
    private var candidates = emptyList<String>()
    // Calculated, and nothing ends these words (no words typed here can do that)
    private var none = false
    private var work: Job? = null
    private var show: () -> Unit = {}

    private fun wordsChanged() {
        work?.cancel()
        work = null
        candidates = emptyList()
        none = false
        show()
    }

    private fun calculate() {
        if (work != null || !seed.isComplete) return
        work = scope.launch {
            // Read here: a scope that has ended starts nothing, and then nothing is copied
            val words = seed.indexes()
            val found = try {
                withContext(Dispatch.background) { Bip39Seed.lastWords(words) }
            } finally {
                words.fill(0)
            }
            work = null
            candidates = found
            none = found.isEmpty()
            show()
        }
        // The button shows the ring until the candidates are in
        show()
    }

    override fun createView(context: Context): View {
        val page = LayoutInflater.from(context).inflate(R.layout.screen_last_word, null)
        page.isSaveFromParentEnabled = false
        page.padForSystemBars()
        fun text(id: Int, vararg args: Any) = String.format(Locale.US, context.getString(id), *args)
        page.findViewById<TopBar>(R.id.last_word_top_bar).apply {
            title = text(R.string.last_word_title)
            onBack = this@LastWordScreen.onBack
        }
        page.findViewById<SegmentedControl>(R.id.last_word_count).apply {
            setOptions(listOf(text(R.string.last_word_11), text(R.string.last_word_23)))
            onSelect = { seed.expected = if (it == 0) 11 else 23 }
        }
        val button = page.findViewById<Button>(R.id.last_word_calculate)
        val entry = SeedEntry(page, seed, dialogs, button)
        val error = page.findViewById<View>(R.id.last_word_error)
        val progress = page.findViewById<View>(R.id.last_word_progress)
        val heading = page.findViewById<TextView>(R.id.last_word_results)
        val chips = page.findViewById<ChipGrid>(R.id.last_word_candidates)
        chips.cell = { WordView(context).widest(3) }
        button.setOnClickListener { calculate() }
        var shown = emptyList<String>()
        show = {
            entry.show()
            val busy = work != null
            button.isEnabled = seed.isComplete && !busy
            button.text = if (busy) "" else text(R.string.last_word_calculate)
            progress.visibility = if (busy) View.VISIBLE else View.GONE
            error.visibility = if (none) View.VISIBLE else View.GONE
            if (shown !== candidates) {
                shown = candidates
                heading.text = text(R.string.last_word_results, shown.size)
                heading.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
                chips.removeAllViews()
                shown.forEachIndexed { index, word ->
                    chips.addView(WordView(context).apply {
                        show(index + 1, word)
                        contentDescription = text(R.string.last_word_candidate, index + 1, shown.size)
                    })
                }
            }
        }
        show()
        return page
    }

    override fun onRemoved() {
        scope.cancel()
        show = {}
        seed.wipe()
        candidates = emptyList()
    }
}
