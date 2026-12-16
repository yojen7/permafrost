package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewTreeObserver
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
        val outcome = try {
            matchesStored(entered)
        } finally {
            entered.fill(0)
            seed.wipe()
        }
        result = when (outcome) {
            PaperBackupResult.MATCH -> PaperBackupResult.MATCH
            PaperBackupResult.MISMATCH -> PaperBackupResult.MISMATCH
            PaperBackupResult.UNAVAILABLE -> null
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
    private var reveal: ResultReveal? = null

    internal fun attachReveal(reveal: ResultReveal, onRender: () -> Unit = {}) {
        this.reveal?.cancel()
        this.reveal = reveal
        var shownResult: PaperBackupResult? = null
        model.attach {
            onRender()
            val visible = model.result == PaperBackupResult.MATCH || model.result == PaperBackupResult.MISMATCH
            if (!visible) {
                reveal.cancel()
            } else if (shownResult != model.result) {
                reveal.schedule()
            }
            shownResult = model.result
        }
    }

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
        val resultReveal = ResultReveal(
            observer = { ViewLayoutObserver(scroll.viewTreeObserver) },
            post = { scroll.post(it) },
            cancelPost = { scroll.removeCallbacks(it) },
            scrollToResult = {
                val content = scroll.getChildAt(0)
                if (content != null && result.visibility == View.VISIBLE) {
                    scroll.scrollTo(0, maxOf(0, content.height - scroll.height))
                }
            },
        )
        attachReveal(resultReveal) {
            entry.show()
            check.isEnabled = model.valid
            invalid.visibility = if (model.seed.isComplete && !model.valid) View.VISIBLE else View.GONE
            when (model.result) {
                PaperBackupResult.MATCH -> result.setText(R.string.backup_check_match)
                PaperBackupResult.MISMATCH -> result.setText(R.string.backup_check_mismatch)
                PaperBackupResult.UNAVAILABLE, null -> result.text = ""
            }
            val visible = model.result == PaperBackupResult.MATCH || model.result == PaperBackupResult.MISMATCH
            result.visibility = if (visible) View.VISIBLE else View.GONE
        }
        return page
    }

    override fun onRemoved() {
        reveal?.cancel()
        reveal = null
        model.close()
    }
}

/**
 * Scrolls the paper-backup result into view on the next layout and once more on the UI queue,
 * keeping the layout observer and posted runnable so leaving the screen cancels both.
 */
internal class ResultReveal(
    private val observer: () -> LayoutObserver,
    private val post: (Runnable) -> Unit,
    private val cancelPost: (Runnable) -> Unit,
    private val scrollToResult: () -> Unit,
) {
    internal interface LayoutObserver {
        val isAlive: Boolean
        fun add(listener: ViewTreeObserver.OnGlobalLayoutListener)
        fun remove(listener: ViewTreeObserver.OnGlobalLayoutListener)
    }

    private var layoutObserver: LayoutObserver? = null
    private var layoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var pendingPost: Runnable? = null

    fun schedule() {
        cancel()
        val target = observer()
        val listener = object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                if (layoutListener !== this) return
                clearListener()
                scrollToResult()
                val posted = object : Runnable {
                    override fun run() {
                        if (pendingPost !== this) return
                        pendingPost = null
                        scrollToResult()
                    }
                }
                pendingPost = posted
                post(posted)
            }
        }
        layoutObserver = target
        layoutListener = listener
        target.add(listener)
    }

    fun cancel() {
        clearListener()
        pendingPost?.let {
            cancelPost(it)
            pendingPost = null
        }
    }

    private fun clearListener() {
        val listener = layoutListener ?: return
        val saved = layoutObserver
        layoutListener = null
        layoutObserver = null
        if (saved != null && saved.isAlive) {
            saved.remove(listener)
        } else {
            observer().takeIf { it.isAlive }?.remove(listener)
        }
    }
}

private class ViewLayoutObserver(private val observer: ViewTreeObserver) : ResultReveal.LayoutObserver {
    override val isAlive: Boolean get() = observer.isAlive
    override fun add(listener: ViewTreeObserver.OnGlobalLayoutListener) = observer.addOnGlobalLayoutListener(listener)
    override fun remove(listener: ViewTreeObserver.OnGlobalLayoutListener) = observer.removeOnGlobalLayoutListener(listener)
}
