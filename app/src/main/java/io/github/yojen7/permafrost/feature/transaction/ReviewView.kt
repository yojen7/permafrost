package io.github.yojen7.permafrost.feature.transaction

import android.content.Context
import android.graphics.Typeface
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.TypefaceSpan
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver.OnPreDrawListener
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.AddressPlace
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.fitAmount
import io.github.yojen7.permafrost.core.ui.views.setLook
import io.github.yojen7.permafrost.core.ui.views.setTextAndIcon
import io.github.yojen7.permafrost.feature.transaction.ScanPSBTViewModel.Stage
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import io.github.yojen7.permafrost.feature.transaction.components.ReviewSummary
import io.github.yojen7.permafrost.feature.transaction.components.feeHint
import io.github.yojen7.permafrost.feature.transaction.components.formatAmount
import io.github.yojen7.permafrost.feature.transaction.components.reviewSummary
import io.github.yojen7.permafrost.feature.transaction.components.sequenceText
import io.github.yojen7.permafrost.feature.transaction.components.text
import io.github.yojen7.permafrost.feature.wallet.details.add
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership

/** What leaves the wallet: the outputs that the summary gives no badge. */
internal fun ReviewSummary.payments(outputs: List<OutputWithType>): List<OutputWithType> =
    outputs.filterIndexed { index, _ -> badges[index] == null }

/**
 * The review of a scanned transaction before signing. It only shows what the domain code decided:
 *
 * - the first card, read like a receipt: what is sent, to which
 *   address or addresses, the network fee, on a red panel when it is over 10% of what is sent or over
 *   1,000 sats/vB, and the total;
 * - the outputs that come back to this wallet, change or receive, each with its address index;
 * - the inputs, and the size and the lock time;
 * - under them, always in sight, Cancel and Sign, which first has to be reached ([SignButton]);
 * - pinned above the transaction, why the last attempt to sign failed.
 *
 * A transaction the signing gate refuses has a page of its own ([RefusalView]).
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
    private val scroll: ScrollView
    private val lastToSee: View
    private val sign: Button
    private val button: SignButton
    private var shown: SignButton.State? = null

    /** What a frame is about to show has been on the screen; the button is changed before it is drawn. */
    private val beforeFrame = OnPreDrawListener {
        button.onFrame(endInSight = lastToSee.bottom <= scroll.scrollY + scroll.height, SystemClock.uptimeMillis())
        !showButton()
    }

    init {
        orientation = VERTICAL
        LayoutInflater.from(context).inflate(R.layout.sign_review, this)
        notice = findViewById(R.id.review_notice_scroll)
        scroll = findViewById(R.id.review_scroll)
        sign = findViewById(R.id.review_sign)

        val summary = reviewSummary(review.details, review.outputs, refused = false)
        button = SignButton(highFee = summary.feeWarnings.isNotEmpty())
        val firstCard = Card(context)
        firstCard.fill(summary, review.details, summary.payments(review.outputs))
        val cards = findViewById<LinearLayout>(R.id.review_cards)
        cards.addView(firstCard)
        lastToSee = cards.addOwn(summary, review.outputs) ?: firstCard
        cards.addTheRest(review.details)

        sign.setOnClickListener {
            when (button.onTap(SystemClock.uptimeMillis())) {
                // Less than what is in sight, so that no line is passed over
                SignButton.Tap.SCROLLS -> scroll.scrollBy(0, scroll.height * 4 / 5)
                SignButton.Tap.SIGNS -> onSign()
                SignButton.Tap.IS_IGNORED -> {}
            }
        }
        // With filterTouchesWhenObscured (the layout), which drops only a touch that came through
        // another app's window: one that arrives while such a window covers any part of this one
        // is dropped too
        sign.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) button.onPress(event.eventTime)
            isObscuredTouch(event.flags)
        }
        findViewById<Button>(R.id.review_cancel).setOnClickListener { onCancel() }
        update(review)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(beforeFrame)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(beforeFrame)
        super.onDetachedFromWindow()
    }

    /** Shows why the last attempt failed, and the state of Sign, that [review] has now. */
    fun update(review: Stage.Reviewing) {
        notice.visibility = if (review.error.isEmpty()) GONE else VISIBLE
        findViewById<TextView>(R.id.review_notice_text).text = review.error
        button.isSigning = review.isSigning
        showButton()
    }

    /** Whether the button has changed. */
    private fun showButton(): Boolean {
        val state = button.state
        if (state == shown) return false
        shown = state
        sign.isEnabled = state != SignButton.State.SIGNING
        when (state) {
            SignButton.State.MORE -> {
                sign.setLook(R.style.Widget_Permafrost_Button_Secondary)
                sign.setTextAndIcon(context.getString(R.string.review_more), R.drawable.ic_chevron_down)
            }
            SignButton.State.SIGN -> {
                sign.setLook(R.style.Widget_Permafrost_Button_Primary)
                sign.setText(R.string.review_sign)
            }
            SignButton.State.SIGN_HIGH_FEE -> {
                sign.setLook(R.style.Widget_Permafrost_Button_DangerOutline)
                sign.setText(R.string.review_sign_high_fee)
            }
            SignButton.State.SIGNING -> sign.setText(R.string.review_signing)
        }
        return true
    }

    private fun Card.fill(summary: ReviewSummary, details: PsbtDetails, payments: List<OutputWithType>) {
        val outOfRange = context.string(R.string.review_out_of_range)
        fun btc(amount: Long?) = amount?.let { formatAmount(it, showInSats = false) }.orEmpty()

        addLines().apply {
            val amount = summary.moving ?: summary.sending
            val label = if (summary.moving != null) R.string.review_moving else R.string.review_sending
            addPair(context.string(label), btc(amount), valueStyle = R.style.TextAppearance_Permafrost_Small)
            addView(Figure(context, amount?.let(::sats), outOfRange))
            if (payments.size > 1) addText(context.string(R.string.review_payments, payments.size), R.style.TextAppearance_Permafrost_Small)
        }
        payments.forEachIndexed { index, payment ->
            addLines().apply {
                if (payments.size == 1) {
                    // Its amount is the figure above
                    addText(context.string(R.string.review_to), R.style.TextAppearance_Permafrost_Caption)
                    addAddress(payment.output.address, AddressPlace.PAYMENT, above = R.dimen.label_gap)
                } else {
                    addAmount(context.string(R.string.review_payment, index + 1, payments.size), sats(payment.output.value))
                    addAddress(payment.output.address, AddressPlace.PAYMENTS, above = R.dimen.label_gap)
                }
            }
        }

        // One that crosses a limit says which, and by how much
        val feeInRed = !summary.feeVerified || summary.feeWarnings.isNotEmpty()
        val red = R.color.danger.takeIf { feeInRed }
        addLines(background = R.color.danger_surface.takeIf { feeInRed }).apply {
            addAmount(context.string(summary.feeLabel.text), context.feeText(details), color = red)
            feeRateText(details)?.let { addText(it, R.style.TextAppearance_Permafrost_Small, red) }
            (summary.feeWarnings.map { it.text(showInSats = true) } + listOfNotNull(summary.feeNote)).forEach {
                addText(it, R.style.TextAppearance_Permafrost_Warning, above = R.dimen.label_gap)
            }
        }
        addLines(background = R.drawable.bg_total).apply {
            val label = if (summary.moving != null) R.string.review_leaves else summary.totalLabel.text
            val total = summary.total?.let(::sats) ?: outOfRange
            addAmount(context.string(label), total, R.style.TextAppearance_Permafrost_Value, R.color.accent, sizes = listOf(24f, 20f))
                .value.typeface = Typeface.DEFAULT_BOLD
            addText(btc(summary.total), R.style.TextAppearance_Permafrost_Small).gravity = Gravity.END
        }
    }

    /** The card of the outputs that come back to this wallet; null when there are none. */
    private fun LinearLayout.addOwn(summary: ReviewSummary, outputs: List<OutputWithType>): Card? {
        val own = outputs.zip(summary.badges).filter { (_, badge) -> badge != null }
        if (own.isEmpty()) return null
        return Card(context).also { card ->
            own.forEach { (output, badge) ->
                val isChange = (output.ownership as? PsbtOutputOwnership.Ours)?.isChange == true
                card.addOutput(if (isChange) context.string(R.string.review_back_to_you) else "", output, badge)
            }
            add(card)
        }
    }

    private fun LinearLayout.addTheRest(details: PsbtDetails) {
        addHeading(context.string(R.string.review_inputs, details.inputs.size))
        add(Card(context).apply {
            details.inputs.forEach { addInput(outpoint(it), R.style.TextAppearance_Permafrost_Outpoint, it, sequenceText(details.version, it.sequence)) }
        }, above = R.dimen.space_2)

        addHeading(context.string(R.string.review_details))
        add(Card(context).apply {
            addSizeAndLock(details)
            feeHint(details, refused = false)?.let { addLines().addText(it, R.style.TextAppearance_Permafrost_Small) }
        }, above = R.dimen.space_2)
    }
}

/** The figure of the review: [amount] on a line of its own, large, with its unit half as large; or [otherwise], in red, when there is none. */
private class Figure(context: Context, amount: String?, otherwise: String) :
    TextView(context, null, 0, R.style.TextAppearance_Permafrost_Value) {

    init {
        includeFontPadding = false
        if (amount == null) {
            text = otherwise
            setTextColor(context.getColor(R.color.danger))
        } else {
            text = SpannableString(amount).apply {
                val unit = amount.indexOf(' ')
                listOf(RelativeSizeSpan(0.5f), TypefaceSpan("sans-serif"), ForegroundColorSpan(context.getColor(R.color.text_secondary)))
                    .forEach { setSpan(it, unit, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        fitAmount(listOf(36f, 28f), room = MeasureSpec.getSize(widthMeasureSpec))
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
 * The scroll view of the review's pinned notice, and of what the scanner says: at most 45% as tall
 * as the room it is given, so that it can never crowd out the transaction or the camera's picture.
 * Past that its text scrolls inside.
 */
class CappedScrollView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    ScrollView(context, attrs) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cap = (MeasureSpec.getSize(heightMeasureSpec) * 0.45f).toInt()
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
    }
}
