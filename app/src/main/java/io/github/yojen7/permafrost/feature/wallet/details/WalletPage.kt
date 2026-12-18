package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.QrView
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars

/*
 * What the wallet screens are built from: a page under a top bar, a column that scrolls, text in
 * one of the theme's appearances, and a QR code that is drawn while a ring shows.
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

/** A QR code on a white square, with the ring over it until the code is set ([show]). */
internal class QrFrame(context: Context, description: CharSequence) : FrameLayout(context) {
    private val code = QrView(context).apply { contentDescription = description }
    private val ring = ProgressBar(context)

    // Said in place of a code that could not be made: never an empty white square (F-092)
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
