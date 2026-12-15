package io.github.yojen7.permafrost.feature.transaction

import android.content.Context
import android.util.AttributeSet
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
import io.github.yojen7.permafrost.data.model.PsbtDetails
import io.github.yojen7.permafrost.domain.service.util.WalletConstants
import io.github.yojen7.permafrost.feature.transaction.ScanPSBTViewModel.Stage
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import io.github.yojen7.permafrost.feature.transaction.components.feeWarnings
import io.github.yojen7.permafrost.feature.transaction.components.formatAmount
import io.github.yojen7.permafrost.feature.transaction.components.formatFeeRate
import io.github.yojen7.permafrost.feature.transaction.components.formatVirtualSize
import io.github.yojen7.permafrost.feature.transaction.components.isSelfSend
import io.github.yojen7.permafrost.feature.transaction.components.lockTimeText
import io.github.yojen7.permafrost.feature.transaction.components.sendingTotal
import io.github.yojen7.permafrost.feature.transaction.components.text
import io.github.yojen7.permafrost.feature.transaction.components.unverifiedFeeNote
import java.util.Locale

/** The line under a NOT YOURS output saying what the badge means. */
private const val CLAIM_MISMATCH_NOTE = "The PSBT marks this output as yours, but it does not pay this wallet."

/** The line under an output that pays this wallet at an address index no wallet scans. */
private const val UNTRACKED_INDEX_NOTE =
    "Untracked: past the first ${WalletConstants.SINGLE_SIG_ADDRESS_GAP} addresses of its " +
        "branch, which Permafrost shows and checks. Your wallets may never find these coins."

/**
 * The review of a scanned transaction before signing. It only shows what the domain code decided:
 *
 * - pinned above the scrolling transaction, the signing gate's refusal (Sign is then disabled), or
 *   why the last attempt failed. No refusal can be waived from here;
 * - the summary: what is sent (every output that isn't this wallet's, change and receive alike),
 *   the network fee, marked unverified or unknown in red when it can't be proven, with a red
 *   warning when it is over 10% of what is sent or over 1,000 sats/vB (Sign stays offered), and
 *   the total, in sats and under it in BTC;
 * - the outputs, each with CHANGE or RECEIVE and its address index ("CHANGE #57") when it pays
 *   this wallet, NOT YOURS when the PSBT claims it for this wallet but it does not derive from its
 *   keys, and the index in red with an "Untracked" note when it pays this wallet at an address
 *   index no wallet scans (both refuse the PSBT: the signing gate);
 * - the inputs, each with its outpoint;
 * - the size, fee rate, structure, and the lock time when there is one;
 * - Sign and Cancel.
 *
 * Amounts are in sats. Addresses and outpoints are in monospace and wrap, so each shows whole.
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
        fill(findViewById(R.id.review_cards), review.details, review.outputs)
        update(review)
    }

    /** Shows the notice and the state of Sign that [review] has now. */
    fun update(review: Stage.Reviewing) {
        // A PSBT this wallet won't sign (Wallet.signPsbt checks again), else the last attempt's failure
        val blocked = review.signBlockedReason
        val text = blocked ?: review.error.takeIf { it.isNotEmpty() }
        notice.visibility = if (text == null) GONE else VISIBLE
        noticeTitle.setText(if (blocked != null) R.string.review_refused_title else R.string.review_failed_title)
        noticeText.text = text
        sign.isEnabled = !review.isSigning && blocked == null
        sign.setText(if (review.isSigning) R.string.review_signing else R.string.review_sign)
    }

    private fun fill(cards: LinearLayout, details: PsbtDetails, outputs: List<OutputWithType>) {
        // Numbers as English (US) writes them, whatever the phone's region
        fun string(id: Int, vararg args: Any) = String.format(Locale.US, context.getString(id), *args)
        fun sats(amount: Long) = formatAmount(amount, showInSats = true)
        val outOfRange = string(R.string.review_out_of_range)
        val unknown = string(R.string.review_unknown)

        // Sum of the outputs leaving this wallet (neither change nor a receive address of ours).
        // Null when the amounts are out of range (see sendingTotal), and then shown as such
        val sending = sendingTotal(details, outputs)
        // Otherwise the fee is only what the PSBT declares, or unknown: shown in red
        val feeVerified = details.fee != null && details.feeVerified
        // A fee over 10% of what is sent, or over 1,000 sats/vB: said in red, Sign still offered
        val warnings = feeWarnings(details, sending)
        // The fee is part of the total only when it is known. Both terms are within 21 million
        // BTC either way, so the sum cannot overflow
        val total = sending?.let { it + (details.fee ?: 0) }

        // The summary first: the answer before the detail. The fee is always shown: one that is
        // only declared, or unknown, says so and why rather than disappearing, since it is what
        // exposes an absurd fee; one that crosses a limit says which, and by how much
        cards.card().apply {
            row(string(R.string.review_sending), sending?.let(::sats) ?: outOfRange, redValue = sending == null)
            row(
                string(if (feeVerified || details.fee == null) R.string.review_fee else R.string.review_fee_unverified),
                details.fee?.let(::sats) ?: if (details.amountsInRange) unknown else outOfRange,
                redLabel = !feeVerified,
                redValue = !feeVerified || warnings.isNotEmpty(),
                notes = warnings.map { it.text(showInSats = true) } + listOfNotNull(unverifiedFeeNote(details)),
            )
            row(
                string(
                    when {
                        feeVerified -> R.string.review_total
                        details.fee == null -> R.string.review_total_without_fee
                        else -> R.string.review_total_unverified
                    }
                ),
                total?.let(::sats) ?: outOfRange,
                underValue = total?.let { formatAmount(it, showInSats = false) },
                // Not for an unverified fee, which is what to check, nor a fee of 0 (see isSelfSend)
                hint = string(R.string.review_self_send).takeIf { isSelfSend(details, sending) },
            )
        }

        cards.heading(string(R.string.review_outputs, details.outputs.size))
        cards.card().apply {
            outputs.forEach { output ->
                row(
                    output.output.address,
                    sats(output.output.value),
                    address = true,
                    dimmed = output.isOurAddress,
                    badge = when {
                        output.claimMismatch -> "NOT YOURS"
                        output.untrackedIndex -> output.addressLabel ?: "UNTRACKED"
                        // "CHANGE #57", "RECEIVE #3": the address of this wallet it pays
                        output.isChangeAddress == true -> output.addressLabel ?: "CHANGE"
                        output.isOurAddress -> output.addressLabel ?: "RECEIVE"
                        else -> null
                    },
                    redBadge = output.claimMismatch || output.untrackedIndex,
                    notes = listOfNotNull(
                        CLAIM_MISMATCH_NOTE.takeIf { output.claimMismatch },
                        UNTRACKED_INDEX_NOTE.takeIf { output.untrackedIndex },
                    ),
                )
            }
        }

        cards.heading(string(R.string.review_inputs, details.inputs.size))
        cards.card().apply {
            details.inputs.forEach { input ->
                row(
                    input.address,
                    sats(input.value),
                    address = true,
                    detail = "${input.prevTxHash.take(8)}...${input.prevTxHash.takeLast(8)}:${input.prevTxIndex}",
                )
            }
        }

        val inputs = details.inputs.size
        val outputCount = details.outputs.size
        val virtualSize = details.virtualSize
        val feeRate = if (details.fee != null && virtualSize != null && virtualSize > 0) {
            formatFeeRate(details.fee, virtualSize)
        } else {
            null
        }
        cards.heading(string(R.string.review_details))
        cards.card().apply {
            // Unknown when an input isn't native segwit, and signing is then refused
            row(
                string(R.string.review_size),
                virtualSize?.let(::formatVirtualSize) ?: unknown,
                redValue = virtualSize == null,
            )
            if (feeRate != null) {
                row(
                    string(if (feeVerified) R.string.review_fee_rate else R.string.review_fee_rate_unverified),
                    feeRate,
                    redLabel = !feeVerified,
                    redValue = !feeVerified,
                )
            }
            row(
                string(R.string.review_structure),
                "$inputs input${if (inputs != 1) "s" else ""} → $outputCount output${if (outputCount != 1) "s" else ""}",
            )
            // The transaction can't be mined before it
            lockTimeText(details.lockTime)?.let { row(string(R.string.review_lock_time), it) }
        }
    }

    private fun LinearLayout.card(): Card = Card(context).also { addView(it, LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }

    private fun LinearLayout.heading(text: String) {
        val view = TextView(context).apply {
            this.text = text
            setTextAppearance(R.style.TextAppearance_Permafrost_Heading)
        }
        addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.space_6)
            bottomMargin = resources.getDimensionPixelSize(R.dimen.space_2)
        })
    }

    /**
     * Adds a row: [label] and at the end [value], with [underValue] under it. An [address] row is
     * in monospace, and [dimmed] for an address of this wallet. Under the label come [detail] (an
     * outpoint), [badge], the [notes] in red and [hint].
     */
    private fun Card.row(
        label: String,
        value: String,
        address: Boolean = false,
        dimmed: Boolean = false,
        redLabel: Boolean = false,
        redValue: Boolean = false,
        underValue: String? = null,
        detail: String? = null,
        badge: String? = null,
        redBadge: Boolean = false,
        notes: List<String> = emptyList(),
        hint: String? = null,
    ) {
        val row = LayoutInflater.from(context).inflate(R.layout.review_row, this, false)
        val red = context.getColor(R.color.danger)
        val secondary = context.getColor(R.color.text_secondary)
        row.findViewById<TextView>(R.id.review_row_label).apply {
            text = label
            if (address) setTextAppearance(R.style.TextAppearance_Permafrost_Mono)
            if (dimmed) setTextColor(secondary)
            if (redLabel) setTextColor(red)
        }
        row.findViewById<TextView>(R.id.review_row_value).apply {
            text = value
            if (dimmed) setTextColor(secondary)
            if (redValue) setTextColor(red)
        }
        if (underValue != null) {
            row.findViewById<TextView>(R.id.review_row_value_under).apply {
                text = underValue
                visibility = VISIBLE
            }
        }
        val under = row.findViewById<LinearLayout>(R.id.review_row_start)
        val gap = resources.getDimensionPixelSize(R.dimen.space_1)
        fun line(text: String, appearance: Int, color: Int? = null, style: Int = 0) {
            val view = TextView(context, null, 0, style).apply {
                this.text = text
                if (appearance != 0) setTextAppearance(appearance)
                if (color != null) setTextColor(color)
            }
            val width = if (style == 0) MATCH_PARENT else WRAP_CONTENT
            under.addView(view, LayoutParams(width, WRAP_CONTENT).apply { topMargin = gap })
        }
        if (detail != null) line(detail, R.style.TextAppearance_Permafrost_Mono, secondary)
        if (badge != null) line(badge, 0, red.takeIf { redBadge }, R.style.Widget_Permafrost_Badge)
        notes.forEach { line(it, R.style.TextAppearance_Permafrost_Small, red) }
        if (hint != null) line(hint, R.style.TextAppearance_Permafrost_Small)
        addView(row)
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
