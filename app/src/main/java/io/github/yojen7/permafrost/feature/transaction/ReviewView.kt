package io.github.yojen7.permafrost.feature.transaction

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.showMessage
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.SINGLE_SIG_ADDRESS_GAP
import io.github.yojen7.permafrost.feature.transaction.ScanPSBTViewModel.Stage
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import io.github.yojen7.permafrost.feature.transaction.components.ReviewSummary
import io.github.yojen7.permafrost.feature.transaction.components.formatAmount
import io.github.yojen7.permafrost.feature.transaction.components.formatFeeRate
import io.github.yojen7.permafrost.feature.transaction.components.formatVirtualSize
import io.github.yojen7.permafrost.feature.transaction.components.feeHint
import io.github.yojen7.permafrost.feature.transaction.components.lockTimeText
import io.github.yojen7.permafrost.feature.transaction.components.reviewSummary
import io.github.yojen7.permafrost.feature.transaction.components.sequenceText
import io.github.yojen7.permafrost.feature.transaction.components.text
import java.util.Locale

/** The line under a NOT YOURS output saying what the badge means. */
private const val CLAIM_MISMATCH_NOTE = "The PSBT marks this output as this wallet's, but it doesn't pay this wallet."

/** The line under an output that pays this wallet at an address index no wallet scans. */
internal fun untrackedIndexNote(): String = String.format(
    Locale.US, "The PSBT marks this as this wallet's, past the first %,d addresses of its branch: your wallets may never look this far for these coins.",
    SINGLE_SIG_ADDRESS_GAP,
)

/**
 * The text and the style of an output's badge. One that the summary gives no [badge] leaves the
 * wallet: it is a PAYMENT, unless the review is [refused]: what it pays may then be in doubt.
 */
internal fun outputBadge(badge: ReviewSummary.Badge?, refused: Boolean): Pair<String, Int>? = when {
    badge == null -> if (refused) null else "PAYMENT" to R.style.Widget_Permafrost_Badge_Accent
    badge.red -> badge.text to R.style.Widget_Permafrost_Badge_Danger
    else -> badge.text to R.style.Widget_Permafrost_Badge
}

/**
 * The review of a scanned transaction before signing. It only shows what the domain code decided:
 *
 * - pinned above the scrolling transaction, the signing gate's refusal (Sign is then disabled), or
 *   why the last attempt failed. No refusal can be waived from here;
 * - the summary: what is sent (every output that isn't this wallet's, change and receive alike),
 *   the network fee, on a red panel when it can't be proven (unverified or unknown), or with a
 *   warning when it is over 10% of what is sent or over 1,000 sats/vB (Sign stays offered), and
 *   the total, in sats and under it in BTC;
 * - the outputs, each under what it is: CHANGE or RECEIVE and its address index ("CHANGE #57")
 *   when it pays this wallet, else PAYMENT; in red, NOT YOURS when the PSBT claims it for this
 *   wallet but it does not derive from its keys, and the index with a note when it pays this
 *   wallet at an address index no wallet scans (both refuse the PSBT: the signing gate);
 * - the inputs, each with its outpoint;
 * - the size, fee rate, structure, and the lock time when there is one;
 * - Sign and Cancel.
 *
 * Blue marks what leaves the wallet, and red only what is wrong. Amounts are in sats. Addresses
 * and outpoints are in monospace and wrap, so each shows whole.
 *
 * @param review the review as first shown; [update] follows it while it is the same transaction
 */
class ReviewView(
    context: Context,
    review: Stage.Reviewing,
    onSign: () -> Unit,
    onCancel: () -> Unit,
) : LinearLayout(context) {

    private val notice: View
    private val noticeTitle: TextView
    private val noticeText: TextView
    private val sign: Button

    // Whether the cards say what they say on a refusal; null until they are filled
    private var filledRefused: Boolean? = null

    init {
        orientation = VERTICAL
        LayoutInflater.from(context).inflate(R.layout.sign_review, this)
        notice = findViewById(R.id.review_notice_scroll)
        noticeTitle = findViewById(R.id.review_notice_title)
        noticeText = findViewById(R.id.review_notice_text)
        sign = findViewById(R.id.review_sign)
        sign.setOnClickListener { onSign() }
        // With filterTouchesWhenObscured (the layout), which drops only a touch that came through
        // another app's window: one that arrives while such a window covers any part of this one
        // is dropped too
        sign.setOnTouchListener { _, event -> isObscuredTouch(event.flags) }
        findViewById<Button>(R.id.review_cancel).setOnClickListener { onCancel() }
        update(review)
    }

    /** Shows the notice and the state of Sign that [review] has now. */
    fun update(review: Stage.Reviewing) {
        // A PSBT this wallet won't sign (Signer.sign checks again), else the last attempt's failure
        val blocked = review.signBlockedReason
        val refused = blocked != null
        // Filled again when a signature that didn't verify refuses what was shown as one to sign
        if (refused != filledRefused) {
            fill(findViewById(R.id.review_cards), review.details, review.outputs, refused)
            filledRefused = refused
        }
        val text = blocked ?: review.error.takeIf { it.isNotEmpty() }
        notice.visibility = if (text == null) GONE else VISIBLE
        noticeTitle.setText(if (blocked != null) R.string.review_refused_title else R.string.review_failed_title)
        noticeText.text = text
        sign.isEnabled = !review.isSigning && blocked == null
        sign.setText(if (review.isSigning) R.string.review_signing else R.string.review_sign)
    }

    private fun fill(cards: LinearLayout, details: PsbtDetails, outputs: List<OutputWithType>, refused: Boolean) {
        // Numbers as English (US) writes them, whatever the phone's region
        fun string(id: Int, vararg args: Any) = String.format(Locale.US, context.getString(id), *args)
        fun sats(amount: Long) = formatAmount(amount, showInSats = true)
        val outOfRange = string(R.string.review_out_of_range)
        val unknown = string(R.string.review_unknown)

        val summary = reviewSummary(details, outputs, refused)
        cards.removeAllViews()

        // The summary first: the answer before the detail. The fee is always shown: one that is
        // only declared, or unknown, says so and why rather than disappearing, since it is what
        // exposes an absurd fee; one that crosses a limit says which, and by how much
        cards.card().apply {
            row(
                string(R.string.review_sending),
                summary.sending?.let(::sats) ?: outOfRange,
                color = R.color.danger.takeIf { summary.sending == null },
                large = true,
            )
            val feeInRed = !summary.feeVerified || summary.feeWarnings.isNotEmpty()
            val fee = row(
                string(summary.feeLabel.text),
                details.fee?.let(::sats) ?: if (details.amountsInRange) unknown else outOfRange,
                color = R.color.danger.takeIf { feeInRed },
                notes = summary.feeWarnings.map { it.text(showInSats = true) } + listOfNotNull(summary.feeNote),
                hint = feeHint(details, refused),
            )
            if (feeInRed) fee.setBackgroundResource(R.color.danger_surface)
            row(
                string(summary.totalLabel.text),
                summary.total?.let(::sats) ?: outOfRange,
                color = R.color.accent,
                btc = summary.total?.let { formatAmount(it, showInSats = false) },
                hint = string(R.string.review_self_send).takeIf { summary.selfSend },
            ).setBackgroundResource(R.drawable.bg_total)
        }

        cards.heading(string(R.string.review_outputs, details.outputs.size))
        cards.card().apply {
            outputs.zip(summary.badges) { output, badge ->
                row(
                    output.output.address,
                    sats(output.output.value),
                    labelStyle = R.style.TextAppearance_Permafrost_Mono,
                    badge = outputBadge(badge, refused),
                    notes = listOfNotNull(
                        CLAIM_MISMATCH_NOTE.takeIf { output.claimMismatch },
                        untrackedIndexNote().takeIf { output.untrackedIndex },
                    ),
                )
            }
        }

        cards.heading(string(R.string.review_inputs, details.inputs.size))
        cards.card().apply {
            details.inputs.forEach { input ->
                row(
                    input.address,
                    // An input that declares no amount is refused; its amount is not 0, but unknown
                    input.value?.let(::sats) ?: unknown,
                    labelStyle = R.style.TextAppearance_Permafrost_Mono,
                    detail = listOfNotNull(
                        "${input.prevTxHash.take(8)}…${input.prevTxHash.takeLast(8)}:${input.prevTxIndex}",
                        sequenceText(details.version, input.sequence),
                    ).joinToString("; "),
                )
            }
        }

        val inputs = details.inputs.size
        val outputCount = details.outputs.size
        val virtualSize = details.virtualSize
        val fee = details.fee
        val feeRate = if (fee != null && virtualSize != null && virtualSize > 0) {
            formatFeeRate(fee, virtualSize)
        } else {
            null
        }
        cards.heading(string(R.string.review_details))
        cards.card().apply {
            fun detail(label: Int, value: String, red: Boolean = false) = row(
                string(label), value, valueStyle = R.style.TextAppearance_Permafrost_BodyStrong, color = R.color.danger.takeIf { red },
            )
            // Unknown when an input isn't native segwit, and signing is then refused
            detail(R.string.review_size, virtualSize?.let(::formatVirtualSize) ?: unknown, red = virtualSize == null)
            if (feeRate != null) {
                detail(if (summary.feeVerified) R.string.review_fee_rate else R.string.review_fee_rate_unverified, feeRate, red = !summary.feeVerified)
            }
            detail(
                R.string.review_structure,
                "$inputs input${if (inputs != 1) "s" else ""} → $outputCount output${if (outputCount != 1) "s" else ""}",
            )
            if (details.version != 2L) detail(R.string.review_version, details.version.toString())
            lockTimeText(details.lockTime, details.inputs.map { it.sequence })?.let { detail(R.string.review_lock_time, it) }
        }
    }

    private fun LinearLayout.card(): Card = Card(context).also { addView(it, LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }

    private fun LinearLayout.heading(text: String) {
        val view = TextView(context).apply {
            this.text = text
            setTextAppearance(R.style.TextAppearance_Permafrost_Heading)
        }
        addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.space_5)
            bottomMargin = resources.getDimensionPixelSize(R.dimen.space_2)
        })
    }

    /**
     * Adds a row: [badge], with its style, then [label] and [value], both in [color] when it has
     * one, and [btc], the value in BTC. Under them come [detail] (an outpoint), the [notes] in red
     * and [hint]. A [large] value is the figure of its card.
     */
    private fun Card.row(
        label: String,
        value: String,
        labelStyle: Int = R.style.TextAppearance_Permafrost_Caption,
        valueStyle: Int = R.style.TextAppearance_Permafrost_Amount,
        color: Int? = null,
        large: Boolean = false,
        btc: String? = null,
        badge: Pair<String, Int>? = null,
        detail: String? = null,
        notes: List<String> = emptyList(),
        hint: String? = null,
    ): View {
        val row = LayoutInflater.from(context).inflate(R.layout.review_row, this, false) as LinearLayout
        fun show(view: TextView, text: String, style: Int, color: Int?) {
            view.text = text
            view.setTextAppearance(style)
            if (color != null) view.setTextColor(context.getColor(color))
        }
        show(row.findViewById(R.id.review_row_label), label, labelStyle, color)
        show(row.findViewById(R.id.review_row_value), value, valueStyle, color)
        if (large) row.findViewById<LabelledValue>(R.id.review_row_line).setLarge()
        row.findViewById<TextView>(R.id.review_row_btc).showMessage(btc)
        if (badge != null) {
            val view = TextView(context, null, 0, badge.second).apply { text = badge.first }
            row.addView(view, 0, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                bottomMargin = resources.getDimensionPixelSize(R.dimen.space_2)
            })
        }
        fun line(text: String, style: Int, color: Int? = null) {
            row.addView(TextView(context).also { show(it, text, style, color) }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = resources.getDimensionPixelSize(R.dimen.space_1)
            })
        }
        if (detail != null) line(detail, R.style.TextAppearance_Permafrost_Mono, R.color.text_secondary)
        notes.forEach { line(it, R.style.TextAppearance_Permafrost_Caption, R.color.danger) }
        if (hint != null) line(hint, R.style.TextAppearance_Permafrost_Small)
        addView(row)
        return row
    }
}

/**
 * A label and its value, on one line when both fit, else the value under the label: however long
 * they are and whatever the font size, neither squeezes the other.
 */
class LabelledValue(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {

    private var large = false

    /** Puts the value under its label in large type, or at its own size when its line can't hold that. */
    fun setLarge() {
        large = true
        val value = getChildAt(1) as TextView
        value.setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_display))
        (value.layoutParams as LayoutParams).gravity = Gravity.START
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = MeasureSpec.getSize(widthMeasureSpec)
        val label = getChildAt(0)
        val value = getChildAt(1) as TextView
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        label.measure(free, free)
        value.measure(free, free)
        if (large && value.measuredWidth > room) {
            value.setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.text_heading))
        }
        val gap = (label.layoutParams as LayoutParams).marginEnd
        val fit = label.measuredWidth + gap + value.measuredWidth <= room
        orientation = if (fit && !large) HORIZONTAL else VERTICAL
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/**
 * Whether a touch with these [flags] (MotionEvent.getFlags) arrived while another app's window
 * covered this one, where the touch landed or anywhere else: such a touch must not press Sign.
 */
internal fun isObscuredTouch(flags: Int): Boolean =
    flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0

/**
 * The scroll view of the review's pinned notice: at most 45% as tall as the room it is given, so
 * the notice can never crowd out the transaction it refers to. Past that its text scrolls inside.
 */
class CappedScrollView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    ScrollView(context, attrs) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cap = (MeasureSpec.getSize(heightMeasureSpec) * 0.45f).toInt()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
    }
}
