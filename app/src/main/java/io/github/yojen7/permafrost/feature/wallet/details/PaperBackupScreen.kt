package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SegmentedControl
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
import io.github.yojen7.permafrost.core.ui.views.showError
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.service.bitcoin.PaperBackupResult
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

/** Checks a paper backup against the open vault without showing its seed or any entered word after the result. */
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
        val check = page.findViewById<Button>(R.id.backup_check_button)
        val entry = SeedEntry(page, model.seed, dialogs)
        val hint = page.findViewById<View>(R.id.backup_check_hint)
        val answer = page.findViewById<TextView>(R.id.backup_check_result)
        check.setOnClickListener { model.check() }
        model.attach {
            // With 24 words there is no room over the keyboard, for this and for Check
            val room = model.seed.expected == 12
            entry.show(footerStays = room)
            hint.visibility = if (room) View.VISIBLE else View.GONE
            check.isEnabled = model.valid
            val match = model.result == PaperBackupResult.MATCH
            answer.setBackgroundResource(if (match) R.drawable.bg_selected else R.drawable.bg_notice_danger)
            answer.setTextColor(context.getColor(if (match) R.color.text_primary else R.color.danger))
            val says = when (model.result) {
                PaperBackupResult.MATCH -> R.string.backup_check_match
                PaperBackupResult.MISMATCH -> R.string.backup_check_mismatch
                PaperBackupResult.UNAVAILABLE -> R.string.backup_check_unavailable
                null -> R.string.import_seed_invalid.takeIf { model.seed.isComplete && !model.valid }
            }
            answer.showError(says?.let(context::getString))
        }
        return page
    }

    override fun onRemoved() = model.close()
}
