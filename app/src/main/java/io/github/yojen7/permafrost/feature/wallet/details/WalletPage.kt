package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.LabelledValue
import io.github.yojen7.permafrost.core.ui.views.QrView
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
import io.github.yojen7.permafrost.domain.Wallet

/*
 * What the wallet screens are built from: a page under a top bar, a column that scrolls, text in
 * one of the theme's appearances, facts in a card, and a QR code that is drawn while a ring shows.
 */

/** A screen's root: [bar] over [content], which takes the rest, clear of the system bars. */
internal fun page(context: Context, bar: TopBar, content: View): View = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    addView(bar)
    addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    padForSystemBars()
}

internal fun topBar(context: Context, title: CharSequence, onBack: () -> Unit) = TopBar(context).also {
    it.title = title
    it.onBack = onBack
}

/** "Account 1", or "Testnet · Account 1": what a screen's addresses, export or signatures belong to. */
internal fun accountInUse(context: Context, wallet: Wallet): String = context.getString(
    if (wallet.isActiveWalletTestnet()) R.string.accounts_account_testnet else R.string.accounts_account,
    wallet.getActiveAccountNumber(),
)

/** A column with the screen's margins, for [scrolling]. */
internal fun column(context: Context) = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    val margin = resources.getDimensionPixelSize(R.dimen.screen_margin)
    setPadding(margin, 0, margin, margin)
}

internal fun scrolling(column: View) = ScrollView(column.context).apply { addView(column) }

/** [text] in [appearance], a TextAppearance.Permafrost style. */
internal fun text(context: Context, appearance: Int, text: CharSequence? = null) = TextView(context).apply {
    setTextAppearance(appearance)
    this.text = text
}

/** Adds [view] to the column, as wide as it, [above] under what is there (a dimension). */
internal fun LinearLayout.add(view: View, above: Int = R.dimen.space_3, width: Int = LinearLayout.LayoutParams.MATCH_PARENT) {
    addView(view, LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
        topMargin = resources.getDimensionPixelSize(above)
        gravity = android.view.Gravity.CENTER_HORIZONTAL
    })
}

/**
 * Adds a fact to the card, [value] beside [label], or under it when the two don't fit on one line.
 * Returns the value's view.
 */
internal fun Card.addFact(label: CharSequence, value: CharSequence, appearance: Int = R.style.TextAppearance_Permafrost_BodyStrong): TextView {
    val fact = LabelledValue(context)
    val side = resources.getDimensionPixelSize(R.dimen.space_4)
    val ends = resources.getDimensionPixelSize(R.dimen.space_3)
    fact.setPadding(side, ends, side, ends)
    fact.label.text = label
    addView(fact)
    return fact.value.apply {
        text = value
        setTextAppearance(appearance)
    }
}

/** Adds a fact to the card, [value] under [label], where it has the whole width. Returns the value's view. */
internal fun Card.addLongFact(label: CharSequence, value: CharSequence, appearance: Int = R.style.TextAppearance_Permafrost_Mono): TextView {
    val row = addRow(label, value)
    row.findViewById<TextView>(R.id.row_title).setTextAppearance(R.style.TextAppearance_Permafrost_Caption)
    return row.findViewById<TextView>(R.id.row_value).apply { setTextAppearance(appearance) }
}

/** A QR code on a white square, with the ring over it until the code is set ([show]). */
internal class QrFrame(context: Context, description: CharSequence) : FrameLayout(context) {
    private val code = QrView(context).apply { contentDescription = description }
    private val ring = ProgressBar(context)

    // Said in place of a code that could not be made: never an empty white square
    private val failure = text(context, R.style.TextAppearance_Permafrost_Body, context.getString(R.string.qr_failed)).apply {
        visibility = View.GONE
        setTextColor(context.getColor(R.color.qr_dark))
    }

    init {
        setBackgroundColor(context.getColor(R.color.qr_light))
        // White around the code, for the quiet zone a scanner looks for: the page is black
        val quiet = resources.getDimensionPixelSize(R.dimen.space_2)
        setPadding(quiet, quiet, quiet, quiet)
        addView(code, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(ring, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER))
        addView(failure, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER))
    }

    /** Shows [bitmap]; a null one (the code could not be made) shows the failure instead of an empty frame. */
    fun show(bitmap: android.graphics.Bitmap?) {
        ring.visibility = View.GONE
        code.setImageBitmap(bitmap)
        code.visibility = if (bitmap == null) View.INVISIBLE else View.VISIBLE
        failure.visibility = if (bitmap == null) View.VISIBLE else View.GONE
    }
}
