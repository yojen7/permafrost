package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SegmentedControl
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
import io.github.yojen7.permafrost.core.ui.views.setLook
import io.github.yojen7.permafrost.core.ui.views.showError
import io.github.yojen7.permafrost.core.ui.views.showMessage
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.service.bitcoin.PaperBackupResult
import io.github.yojen7.permafrost.feature.wallet.create.SECOND_TAP_MS
import io.github.yojen7.permafrost.feature.wallet.create.SeedEntry
import io.github.yojen7.permafrost.feature.wallet.create.SeedWords
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/** The words and one check of a paper backup. The entered entropy copy is wiped here. */
internal class PaperBackupCheck(
    private val matchesStored: (ByteArray) -> PaperBackupResult,
    private val onValidationEntropy: (ByteArray) -> Unit = {},
) {
    val seed = SeedWords(12, ::wordsChanged)
    var valid = false
        private set
    var result: PaperBackupResult? = null
        private set
    private var show: () -> Unit = {}

    fun attach(show: () -> Unit) {
        this.show = show
        show()
    }

    private fun wordsChanged() {
        result = null
        val entropy = seed.entropy()
        valid = try {
            entropy?.also(onValidationEntropy) != null
        } finally {
            entropy?.fill(0)
        }
        show()
    }

    fun check() {
        if (!valid) return
        val entered = seed.entropy() ?: return
        result = try {
            matchesStored(entered)
        } finally {
            entered.fill(0)
            seed.wipe()
        }
        show()
    }

    fun close() {
        show = {}
        seed.wipe()
    }
}

/**
 * Checks a paper backup against the open vault without showing its seed. The answer is a page of its
 * own in place of the words, which are wiped before it shows; Back leaves the screen from either.
 */
class PaperBackupScreen(
    wallet: Wallet,
    private val dialogs: DialogRegistry,
    private val onBack: () -> Unit,
) : Screen(Route.BACKUP_CHECK) {

    internal val model = PaperBackupCheck(wallet::matchesPaperBackup)

    override fun createView(context: Context): View {
        val page = LayoutInflater.from(context).inflate(R.layout.screen_backup_check, null)
        page.isSaveFromParentEnabled = false
        page.padForSystemBars()
        page.findViewById<TopBar>(R.id.backup_check_top_bar).apply {
            title = context.getString(R.string.backup_check_title)
            onBack = this@PaperBackupScreen.onBack
        }

        page.findViewById<SegmentedControl>(R.id.backup_check_word_count).apply {
            setOptions(listOf(context.getString(R.string.import_12_words), context.getString(R.string.import_24_words)))
            onSelect = { model.seed.expected = if (it == 0) 12 else 24 }
        }
        val words = page.findViewById<View>(R.id.backup_check_words)
        val hint = page.findViewById<View>(R.id.backup_check_hint)
        val entry = SeedEntry(page, model.seed, dialogs)
        val invalid = page.findViewById<TextView>(R.id.backup_check_invalid)
        val check = page.findViewById<Button>(R.id.backup_check_button)
        check.setOnClickListener { model.check() }

        val answer = page.findViewById<View>(R.id.backup_check_result)
        // The words are wiped already: this drops the answer, and they can be typed again
        page.findViewById<View>(R.id.backup_check_again).setOnClickListener { model.seed.wipe() }
        var answered = 0L
        page.findViewById<View>(R.id.backup_check_close).setOnClickListener {
            // "Check" was in this place: the second of two quick taps on it would take the answer away unread
            if (SystemClock.uptimeMillis() - answered >= SECOND_TAP_MS) onBack.invoke()
        }
        model.attach {
            // With 24 words there is no room over the keyboard, for this and for Check
            val room = model.seed.expected == 12
            entry.show(footerStays = room)
            hint.visibility = if (room) View.VISIBLE else View.GONE
            invalid.showError(context.getString(R.string.import_seed_invalid).takeIf { model.seed.isComplete && !model.valid })
            check.isEnabled = model.valid
            val result = model.result
            words.visibility = if (result == null) View.VISIBLE else View.GONE
            answer.visibility = if (result == null) View.GONE else View.VISIBLE
            if (result != null) {
                answered = SystemClock.uptimeMillis()
                showAnswer(page, result)
            }
        }
        return page
    }

    private fun showAnswer(page: View, result: PaperBackupResult) {
        val context = page.context
        val match = result == PaperBackupResult.MATCH
        val (mark, heading, answer, more) = when (result) {
            PaperBackupResult.MATCH -> listOf(R.drawable.ic_check,
                R.string.backup_check_match_title, R.string.backup_check_match, R.string.backup_check_match_more)
            PaperBackupResult.MISMATCH -> listOf(R.drawable.ic_cross,
                R.string.backup_check_mismatch_title, R.string.backup_check_mismatch, R.string.backup_check_mismatch_more)
            // No answer, so nothing that could be taken for a "no match"
            PaperBackupResult.UNAVAILABLE -> listOf(R.drawable.ic_warning, null, R.string.backup_check_unavailable, null)
        }
        for ((id, says) in listOf(R.id.backup_check_heading to heading, R.id.backup_check_answer to answer, R.id.backup_check_more to more)) {
            page.findViewById<TextView>(id).showMessage(says?.let(context::getString))
        }
        page.findViewById<ImageView>(R.id.backup_check_mark).apply {
            setImageResource(mark!!)
            imageTintList = context.getColorStateList(if (match) R.color.on_accent else R.color.danger)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (match) setColor(context.getColor(R.color.accent))
                else setStroke(resources.getDimensionPixelSize(R.dimen.mark_stroke), context.getColor(R.color.danger))
            }
        }
        page.findViewById<View>(R.id.backup_check_again).visibility = if (match) View.GONE else View.VISIBLE
        page.findViewById<Button>(R.id.backup_check_close).apply {
            setText(if (match) R.string.backup_check_done else R.string.backup_check_close)
            setLook(if (match) R.style.Widget_Permafrost_Button_Primary else R.style.Widget_Permafrost_Button_Secondary)
        }
    }

    override fun onRemoved() = model.close()
}
