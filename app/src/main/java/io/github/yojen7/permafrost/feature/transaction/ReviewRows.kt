package io.github.yojen7.permafrost.feature.transaction

import android.content.Context
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.AddressPlace
import io.github.yojen7.permafrost.core.ui.views.AddressView
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.LabelledValue
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import io.github.yojen7.permafrost.feature.transaction.components.ReviewSummary
import io.github.yojen7.permafrost.feature.transaction.components.formatAmount
import io.github.yojen7.permafrost.feature.transaction.components.formatFeeRate
import io.github.yojen7.permafrost.feature.transaction.components.formatVirtualSize
import io.github.yojen7.permafrost.feature.transaction.components.lockTimeText
import io.github.yojen7.permafrost.feature.wallet.details.add
import io.github.yojen7.permafrost.feature.wallet.details.text
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtInput
import io.github.yojen7.permafrost.signer.SINGLE_SIG_ADDRESS_GAP
import java.util.Locale

/*
 * What a transaction's cards are made of, on the review and in a refusal's full list. Amounts are in
 * sats, addresses whole and in groups of four; an outpoint shows the first and last 8 characters of
 * its transaction ID.
 */

/** The line under an output that isn't this wallet's though the PSBT says so. */
private const val CLAIM_MISMATCH_NOTE = "The PSBT marks this output as this wallet's, but it doesn't pay this wallet."

/** The line under an output that pays this wallet at an address index no wallet scans. */
internal fun untrackedIndexNote(): String = String.format(
    Locale.US, "The PSBT marks this as this wallet's, past the first %,d addresses of its branch: your wallets may never look this far for these coins.",
    SINGLE_SIG_ADDRESS_GAP,
)

/** A string with its numbers as English (US) writes them, whatever the phone's region. */
internal fun Context.string(id: Int, vararg args: Any): String = String.format(Locale.US, getString(id), *args)

internal fun sats(amount: Long): String = formatAmount(amount, showInSats = true)

/** The fee, or why there is none to show. */
internal fun Context.feeText(details: PsbtDetails): String =
    details.fee?.let(::sats) ?: string(if (details.amountsInRange) R.string.review_unknown else R.string.review_out_of_range)

/** The fee's rate; null when the fee or the size is unknown. */
internal fun feeRateText(details: PsbtDetails): String? {
    val size = details.virtualSize ?: return null
    return details.fee?.takeIf { size > 0 }?.let { formatFeeRate(it, size) }
}

/** The heading of the next card. */
internal fun LinearLayout.addHeading(text: String, above: Int = R.dimen.space_5) =
    add(text(context, R.style.TextAppearance_Permafrost_Heading, text), above)

/** Adds a row to the card, to be filled line by line. One with a [background] of its own is under no divider. */
internal fun Card.addLines(background: Int? = null): LinearLayout {
    val side = resources.getDimensionPixelSize(R.dimen.space_4)
    val ends = resources.getDimensionPixelSize(R.dimen.card_padding)
    val lines = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        if (background != null) setBackgroundResource(background)
        setPadding(side, ends, side, ends)
    }
    addView(lines, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        // Drawn over the divider
        if (background != null) topMargin = -resources.getDimensionPixelSize(R.dimen.stroke)
    })
    return lines
}

/** Adds a line: [label], and [value] at the other end of it, or under it when both don't fit. Both are in [color] when it has one. */
internal fun LinearLayout.addPair(
    label: String,
    value: String,
    labelStyle: Int = R.style.TextAppearance_Permafrost_Caption,
    valueStyle: Int = R.style.TextAppearance_Permafrost_Value,
    color: Int? = null,
): LabelledValue = LabelledValue(context, valueStyle = valueStyle).also {
    it.label.text = label
    it.label.setTextAppearance(labelStyle)
    it.value.text = value
    if (color != null) listOf(it.label, it.value).forEach { view -> view.setTextColor(context.getColor(color)) }
    addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
}

/** [addPair] for an [amount], which stays whole on one line: in one of [sizes], or smaller yet. */
internal fun LinearLayout.addAmount(
    label: String,
    amount: String,
    labelStyle: Int = R.style.TextAppearance_Permafrost_Caption,
    color: Int? = null,
    sizes: List<Float> = listOf(18f),
): LabelledValue = addPair(label, amount, labelStyle, color = color).also { it.amountSizes = sizes }

internal fun LinearLayout.addText(text: String, style: Int, color: Int? = null, above: Int? = null): TextView =
    text(context, style, text).also {
        if (color != null) it.setTextColor(context.getColor(color))
        addLine(it, above)
    }

internal fun LinearLayout.addAddress(address: String, place: AddressPlace, above: Int = R.dimen.space_2) =
    addLine(AddressView(context).apply { showAddress(address, place) }, above)

private fun LinearLayout.addLine(view: TextView, above: Int?) = addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
    if (above != null) topMargin = resources.getDimensionPixelSize(above)
})

/**
 * Adds [output], after [label]: its [badge], in red when that is what is wrong with it, its amount and
 * its address, and what a red one means. The label is red as well when it is [refused].
 */
internal fun Card.addOutput(label: String, output: OutputWithType, badge: ReviewSummary.Badge?, refused: Boolean = false) = addLines().run {
    val line = addAmount(label, sats(output.output.value))
    if (refused) line.label.setTextColor(context.getColor(R.color.danger))
    if (badge != null) {
        val style = if (badge.red) R.style.Widget_Permafrost_Badge_Danger else R.style.Widget_Permafrost_Badge
        line.start.addView(text(context, style, badge.text), 0, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            marginEnd = resources.getDimensionPixelSize(R.dimen.space_2)
        })
    }
    addAddress(output.output.address, AddressPlace.OWN)
    if (output.claimMismatch) addNote(CLAIM_MISMATCH_NOTE)
    if (output.untrackedIndex) addNote(untrackedIndexNote())
}

/** What is wrong, in red under what it is about. */
internal fun LinearLayout.addNote(text: String) = addText(text, R.style.TextAppearance_Permafrost_Caption, R.color.danger, above = R.dimen.label_gap)

/** The outpoint that [input] spends. */
internal fun outpoint(input: PsbtInput): String = input.run { "${prevTxHash.take(8)}…${prevTxHash.takeLast(8)}:$prevTxIndex" }

/** An input's amount. One that declares none is refused; its amount is not 0, but unknown. */
internal fun Context.amountText(input: PsbtInput): String = input.value?.let(::sats) ?: string(R.string.review_unknown)

/** Adds [input], after [label]: its amount, its address and the [details] of it that there are. The label is red when it is [refused]. */
internal fun Card.addInput(label: String, labelStyle: Int, input: PsbtInput, vararg details: String?, refused: Boolean = false) = addLines().run {
    val line = addAmount(label, context.amountText(input), labelStyle)
    if (refused) line.label.setTextColor(context.getColor(R.color.danger))
    addAddress(input.address, AddressPlace.OWN)
    val detail = details.filterNotNull().joinToString("; ")
    if (detail.isNotEmpty()) addText(detail, R.style.TextAppearance_Permafrost_Outpoint, above = R.dimen.label_gap)
}

/** Adds the size, and the version and the lock time when there is something to say about them. */
internal fun Card.addSizeAndLock(details: PsbtDetails) {
    // Unknown when an input isn't native segwit, and signing is then refused
    val size = details.virtualSize?.let(::formatVirtualSize)
    addLines().addPair(context.string(R.string.review_size), size ?: context.string(R.string.review_unknown), color = R.color.danger.takeIf { size == null })
    if (details.version != 2L) addLines().addPair(context.string(R.string.review_version), details.version.toString())
    lockTimeText(details.lockTime, details.inputs.map { it.sequence })?.let { addLines().addPair(context.string(R.string.review_lock_time), it) }
}
