package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewTreeObserver.OnGlobalLayoutListener
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SegmentedControl
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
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

        val counts = Bip39Seed.WORD_COUNTS.sorted()
        page.findViewById<SegmentedControl>(R.id.backup_check_word_count).apply {
            setOptions(counts.map(Int::toString))
            onSelect = { model.seed.expected = counts[it] }
        }
        val scroll = page.findViewById<ScrollView>(R.id.backup_check_scroll)
        val check = page.findViewById<Button>(R.id.backup_check_button)
        val entry = SeedEntry(page, model.seed, dialogs, check)
        val invalid = page.findViewById<TextView>(R.id.backup_check_invalid)
        val result = page.findViewById<TextView>(R.id.backup_check_result)
        check.setOnClickListener { model.check() }
        val scrollToResult = Runnable {
            if (result.visibility == View.VISIBLE) scroll.scrollTo(0, maxOf(0, scroll.getChildAt(0).height - scroll.height))
        }
        model.attach {
            entry.show()
            check.isEnabled = model.valid
            invalid.visibility = if (model.seed.isComplete && !model.valid) View.VISIBLE else View.GONE
            when (model.result) {
                PaperBackupResult.MATCH -> result.setText(R.string.backup_check_match)
                PaperBackupResult.MISMATCH -> result.setText(R.string.backup_check_mismatch)
                PaperBackupResult.UNAVAILABLE -> result.setText(R.string.backup_check_unavailable)
                null -> result.text = ""
            }
            result.visibility = if (model.result != null) View.VISIBLE else View.GONE
            // The keyboard comes back with the result: once the page has been laid out again, scroll
            // the result into view above it, and once more after that
            if (model.result != null) {
                val observer = scroll.viewTreeObserver
                observer.addOnGlobalLayoutListener(object : OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        observer.removeOnGlobalLayoutListener(this)
                        scrollToResult.run()
                        scroll.post(scrollToResult)
                    }
                })
            }
        }
        return page
    }

    override fun onRemoved() = model.close()
}
