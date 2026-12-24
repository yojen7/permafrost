package io.github.yojen7.permafrost.feature.transaction

import android.content.Context
import android.graphics.Paint
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.LineHeightSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.AddressPlace
import io.github.yojen7.permafrost.core.ui.views.AddressView
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.feature.transaction.ScanPSBTViewModel.Stage
import io.github.yojen7.permafrost.feature.transaction.components.FeeWarning
import io.github.yojen7.permafrost.feature.transaction.components.reviewSummary
import io.github.yojen7.permafrost.feature.transaction.components.sequenceText
import io.github.yojen7.permafrost.feature.transaction.components.text
import io.github.yojen7.permafrost.feature.wallet.details.add
import io.github.yojen7.permafrost.feature.wallet.details.column
import io.github.yojen7.permafrost.feature.wallet.details.scrolling
import io.github.yojen7.permafrost.feature.wallet.details.text
import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal

/**
 * A transaction that Permafrost won't sign: why, and the outputs or inputs that stop it. No refusal
 * can be waived from here; the one way on is back to the wallet. The whole transaction can be shown in
 * place of the reason, its outputs and inputs by the numbers that the reason names them by.
 *
 * @param bar the screen's top bar: the reason has a heading of its own, the whole transaction its title there
 */
class RefusalView(
    context: Context,
    private val review: Stage.Reviewing,
    private val refusal: SigningRefusal,
    private val bar: TopBar,
    private val onBack: () -> Unit,
) : LinearLayout(context) {

    init {
        orientation = VERTICAL
        bar.titleView.setTextColor(context.getColor(R.color.danger))
        show(whole = false)
    }

    private fun show(whole: Boolean) {
        removeAllViews()
        bar.title = if (whole) context.getString(R.string.refusal_title) else ""
        val column = column(context)
        if (whole) {
            column.addView(switch(R.string.refusal_hide_all, R.drawable.ic_chevron_up) { show(whole = false) })
            column.addTransaction()
        } else {
            column.addText(context.getString(R.string.refusal_heading), R.style.TextAppearance_Permafrost_Display, R.color.danger, above = R.dimen.space_2)
                .includeFontPadding = false
            column.add(reasonView(refusal.reason))
            refusal.outputs.forEach {
                val output = review.details.outputs[it.outputIndex]
                column.addRefused(outputLabel(it.outputIndex, notYours = it is OutputSigningRefusal.ClaimMismatch), sats(output.value), output.address)
            }
            refusal.inputs.forEach {
                val input = review.details.inputs[it.inputIndex]
                column.addRefused(context.string(R.string.review_input, it.inputIndex), context.amountText(input), input.address)
            }
            column.add(switch(R.string.refusal_show_all, R.drawable.ic_chevron_down) { show(whole = true) })
        }
        addView(scrolling(column), LayoutParams(MATCH_PARENT, 0, 1f))
        val footer = if (whole) R.style.Widget_Permafrost_Footer_Lined else R.style.Widget_Permafrost_Footer
        addView(FrameLayout(context, null, 0, footer).apply {
            addView(Button(context).apply {
                setText(R.string.refusal_back)
                setOnClickListener { onBack() }
            })
        })
    }

    private fun outputLabel(index: Int, notYours: Boolean) =
        context.string(if (notYours) R.string.review_output_not_yours else R.string.review_output, index)

    /** The first sentence of [reason] large, and the rest under it. */
    private fun reasonView(reason: String): TextView {
        val end = firstSentenceEnd(reason)
        val shown = SpannableStringBuilder(reason)
        shown.setSpan(RelativeSizeSpan(19 / 17f), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        shown.setSpan(ForegroundColorSpan(context.getColor(R.color.text_secondary)), end, shown.length, Spanned.SPAN_EXCLUSIVE_INCLUSIVE)
        if (shown.startsWith(" ", end)) {
            shown.insert(end + 1, "\n")
            shown.setSpan(Gap(resources.getDimensionPixelSize(R.dimen.space_3)), 0, end + 2, Spanned.SPAN_PARAGRAPH)
        }
        return text(context, R.style.TextAppearance_Permafrost_Body, shown)
    }

    /** Room under a paragraph. */
    private class Gap(private val height: Int) : LineHeightSpan {
        override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanStart: Int, lineHeight: Int, metrics: Paint.FontMetricsInt) {
            if (text[end - 1] != '\n') return
            metrics.descent += height
            metrics.bottom += height
        }
    }

    /** What stops the transaction: an output or an input, with its address in a red box. */
    private fun LinearLayout.addRefused(label: String, amount: String, address: String) {
        add(LinearLayout(context).apply {
            orientation = VERTICAL
            addAmount(label, amount).label.setTextColor(context.getColor(R.color.danger))
            add(FrameLayout(context).apply {
                val side = resources.getDimensionPixelSize(R.dimen.space_5)
                val ends = resources.getDimensionPixelSize(R.dimen.space_4)
                setBackgroundResource(R.drawable.bg_refused)
                setPadding(side, ends, side, ends)
                addView(AddressView(context).apply { showAddress(address, AddressPlace.REFUSAL) })
            }, above = R.dimen.space_2)
        }, above = R.dimen.space_6)
    }

    /** The line to tap for the other of the two: the reason, or the whole transaction. */
    private fun switch(label: Int, chevron: Int, onClick: () -> Unit) =
        text(context, R.style.TextAppearance_Permafrost_Row, context.getString(label)).apply {
            val size = resources.getDimensionPixelSize(R.dimen.space_5)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(context.getColor(R.color.accent))
            gravity = Gravity.CENTER_VERTICAL
            minHeight = resources.getDimensionPixelSize(R.dimen.touch_min)
            setCompoundDrawablesRelative(null, null, context.getDrawable(chevron)!!.apply { setBounds(0, 0, size, size) }, null)
            compoundDrawableTintList = context.getColorStateList(R.color.outline)
            setOnClickListener { onClick() }
        }

    private fun LinearLayout.addTransaction() {
        val details = review.details
        val summary = reviewSummary(details, review.outputs, refused = true)

        addHeading(context.string(R.string.review_outputs, details.outputs.size), above = R.dimen.space_3)
        add(Card(context).apply {
            review.outputs.zip(summary.badges).forEachIndexed { index, (output, badge) ->
                val refused = output.claimMismatch || refusal.outputs.any { it.outputIndex == index }
                addOutput(outputLabel(index, output.claimMismatch), output, badge.takeUnless { output.claimMismatch }, refused)
            }
        }, above = R.dimen.space_2)

        addHeading(context.string(R.string.review_inputs, details.inputs.size))
        add(Card(context).apply {
            details.inputs.forEachIndexed { index, input ->
                addInput(
                    context.string(R.string.review_input, index), R.style.TextAppearance_Permafrost_Caption, input,
                    outpoint(input), sequenceText(details.version, input.sequence),
                    refused = refusal.inputs.any { it.inputIndex == index },
                )
            }
        }, above = R.dimen.space_2)

        addHeading(context.string(R.string.review_details))
        add(Card(context).apply {
            // The fee is always shown: one that is only declared, or unknown, says so and why
            addLines().apply {
                addAmount(context.string(summary.feeLabel.text), context.feeText(details), color = R.color.danger.takeIf { !summary.feeVerified || summary.feeWarnings.isNotEmpty() })
                (summary.feeWarnings.map { it.text(showInSats = true) } + listOfNotNull(summary.feeNote)).forEach { addNote(it) }
            }
            feeRateText(details)?.let { rate ->
                val red = !summary.feeVerified || summary.feeWarnings.any { it is FeeWarning.Rate }
                val label = if (summary.feeVerified) R.string.review_fee_rate else R.string.review_fee_rate_unverified
                addLines().addPair(context.string(label), rate, color = R.color.danger.takeIf { red })
            }
            addSizeAndLock(details)
        }, above = R.dimen.space_2)
    }
}

/** Where the first sentence of a refusal's [reason] ends, after its period. */
internal fun firstSentenceEnd(reason: String): Int = Regex("\\.(?=\\s|$)").find(reason)?.let { it.range.last + 1 } ?: reason.length
