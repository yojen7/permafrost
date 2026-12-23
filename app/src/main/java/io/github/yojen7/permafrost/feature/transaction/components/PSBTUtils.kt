package io.github.yojen7.permafrost.feature.transaction.components

import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtOutput
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.moneyTotal
import io.github.yojen7.permafrost.signer.formatSats
import io.github.yojen7.permafrost.btc.Satoshi
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.absoluteValue

/** Satoshis in one bitcoin. */
private const val SATS_PER_BTC = 100_000_000L

/**
 * An amount as the review shows it, in English (US) whatever the phone's region: in sats with a
 * comma between thousands ("1,234,567 sats", "1 sat": [formatSats]), or in BTC with a
 * point before up to eight decimals and no trailing zeros ("0.0012 BTC"). BTC is worked out in
 * whole numbers, so no amount is rounded.
 */
fun formatAmount(satoshis: Long, showInSats: Boolean): String =
    if (showInSats) formatSats(satoshis) else "${formatBtc(satoshis)} BTC"

/** [satoshis] in BTC, as [formatAmount] writes it, without the unit. */
private fun formatBtc(satoshis: Long): String {
    val sign = if (satoshis < 0) "-" else ""
    // Each part's absolute value, never the amount's: that would overflow at Long.MIN_VALUE
    val whole = (satoshis / SATS_PER_BTC).absoluteValue
    val fraction = (satoshis % SATS_PER_BTC).absoluteValue
    if (fraction == 0L) return "$sign$whole"
    return "$sign$whole." + fraction.toString().padStart(8, '0').trimEnd('0')
}

/**
 * The estimated rate of [fee] sats over [virtualSize] vbytes as the review shows it, in English
 * (US) whatever the phone's region: "≈1.00 sats/vB", grouped as amounts are from 1,000 on.
 * Worked out in decimal, not through a Double, and rounded up at the second decimal from the
 * estimated size: one just over 1,000 sats/vB reads "≈1,000.01", never "≈1,000.00".
 */
fun formatFeeRate(fee: Long, virtualSize: Int): String = "≈${feeRate(fee, virtualSize)}"

private fun feeRate(fee: Long, virtualSize: Int): String {
    val rate = BigDecimal.valueOf(fee).divide(BigDecimal.valueOf(virtualSize.toLong()), 2, RoundingMode.CEILING)
    return String.format(Locale.US, "%,.2f sats/vB", rate)
}

/**
 * A transaction's estimated size as the review shows it, in English (US) whatever the phone's
 * region, with a comma between thousands as amounts have: "≈141 vB", "≈1,234 vB".
 */
fun formatVirtualSize(virtualSize: Int): String = "≈${String.format(Locale.US, "%,d vB", virtualSize)}"

/**
 * An output and whose it is. One that the PSBT only claims for the wallet, or that pays it at an index
 * no wallet scans, counts as sent and is flagged: coins no wallet will find are as good as gone until
 * searched for.
 */
data class OutputWithType(val output: PsbtOutput, val ownership: PsbtOutputOwnership) {
    val isOurAddress: Boolean get() = ownership is PsbtOutputOwnership.Ours
    val claimMismatch: Boolean get() = ownership is PsbtOutputOwnership.ClaimMismatch
    val untrackedIndex: Boolean get() = ownership is PsbtOutputOwnership.UntrackedIndex

    /** The badge of an output that pays this wallet, with its address index: "CHANGE #57", "RECEIVE #3". */
    val addressLabel: String?
        get() = when (ownership) {
            is PsbtOutputOwnership.Ours -> label(ownership.isChange, ownership.index)
            is PsbtOutputOwnership.UntrackedIndex -> label(ownership.isChange, ownership.index)
            PsbtOutputOwnership.External, PsbtOutputOwnership.ClaimMismatch -> null
        }

    private fun label(isChange: Boolean, index: Long) =
        "${if (isChange) "CHANGE" else "RECEIVE"} #${"%,d".format(Locale.US, index)}"
}

/**
 * What the review shows as "Sending": the [outputs] that leave the wallet (neither change nor a
 * receive address of ours), summed as the signer sums amounts. Null past 21 million BTC, where
 * `sumOf` would wrap, and whenever [details]' amounts are out of range at all: the inputs, or our
 * own outputs, may be what overflows, and an ordinary "Sending" and total beside them would make
 * an impossible transaction look normal.
 */
internal fun sendingTotal(details: PsbtDetails, outputs: List<OutputWithType>): Long? =
    moneyTotal(outputs.filter { !it.isOurAddress }.map { it.output.value })
        ?.takeIf { details.amountsInRange }

/**
 * Whether only the fee leaves the account: nothing is [sent][sendingTotal], and the fee is known and
 * verified. Not when it is unverified, since it is then what to check rather than
 * a reassurance, nor when it is 0: a real self-send pays one, and what moves nothing at all (a
 * message-signing request) is no self-send.
 */
internal fun isSelfSend(details: PsbtDetails, sending: Long?): Boolean {
    val fee = details.fee ?: return false
    return sending == 0L && details.feeVerified && fee > 0
}

/**
 * The fee's red qualification: an unknown or unproven amount. A transaction of several inputs
 * without every previous transaction opens the review with its declared fee, but the signing gate
 * disables Sign.
 */
internal fun feeNote(details: PsbtDetails): String? = when {
    !details.amountsInRange ->
        "An amount is negative or over 21 million BTC, or the total exceeds 21 million BTC. This transaction can never be valid."
    details.fee == null -> "An input doesn't state its amount, so the fee can't be worked out."
    !details.feeVerified -> "Previous transactions are missing, so this fee is only what the PSBT claims."
    else -> null
}

/** The grey line under a verified one-input fee. Not on a refusal, which signs nothing. */
internal fun feeHint(details: PsbtDetails, refused: Boolean): String? =
    "One input: the signature covers its amount. If the PSBT misstates it, the signed transaction won't be valid."
        .takeIf { !refused && details.fee != null && details.feeVerified && details.inputs.size == 1 && details.virtualSize != null }

/**
 * What the review's summary card and output badges say, as values: the view only formats them.
 *
 * @property sending see [sendingTotal]; null is shown as out of range
 * @property feeVerified false for a fee that is only what the PSBT declares, or unknown: shown in red
 * @property feeWarnings a fee over 10% of what is sent, or over 1,000 sats/vB: said in red, Sign still offered
 * @property total [sending] and the fee when it is known; null is shown as out of range
 * @property moving what the outputs hold when every one is the account's own and only the fee leaves it
 *   ([isSelfSend]), shown in place of a [sending] of 0; else null, as on a refusal, where an input may
 *   not be this wallet's
 * @property badges one per output, in order; null for an output that gets none
 */
internal class ReviewSummary(
    val sending: Long?,
    val feeLabel: FeeLabel,
    val feeVerified: Boolean,
    val feeWarnings: List<FeeWarning>,
    val feeNote: String?,
    val totalLabel: TotalLabel,
    val total: Long?,
    val moving: Long?,
    val badges: List<Badge?>,
) {
    enum class FeeLabel(val text: Int) {
        FEE(R.string.review_fee),
        UNVERIFIED(R.string.review_fee_unverified),
    }

    enum class TotalLabel(val text: Int) {
        TOTAL(R.string.review_total),
        WITHOUT_FEE(R.string.review_total_without_fee),
        UNVERIFIED(R.string.review_total_unverified),
    }

    class Badge(val text: String, val red: Boolean)
}

internal fun reviewSummary(details: PsbtDetails, outputs: List<OutputWithType>, refused: Boolean): ReviewSummary {
    val sending = sendingTotal(details, outputs)
    val fee = details.fee
    val feeVerified = fee != null && details.feeVerified
    return ReviewSummary(
        sending = sending,
        feeLabel = if (feeVerified || fee == null) ReviewSummary.FeeLabel.FEE else ReviewSummary.FeeLabel.UNVERIFIED,
        feeVerified = feeVerified,
        feeWarnings = feeWarnings(details, sending),
        feeNote = feeNote(details),
        totalLabel = when {
            feeVerified -> ReviewSummary.TotalLabel.TOTAL
            fee == null -> ReviewSummary.TotalLabel.WITHOUT_FEE
            else -> ReviewSummary.TotalLabel.UNVERIFIED
        },
        // Both terms are within 21 million BTC, so the sum cannot overflow
        total = sending?.let { it + (fee ?: 0) },
        // Every output, not only nothing sent: one to someone else can hold 0 sats
        moving = outputs.sumOf { it.output.value }
            .takeIf { !refused && isSelfSend(details, sending) && outputs.all { it.isOurAddress } },
        badges = outputs.map { output ->
            val text = if (output.claimMismatch) "NOT YOURS" else output.addressLabel
            text?.let { ReviewSummary.Badge(it, red = output.claimMismatch || output.untrackedIndex) }
        },
    )
}

/** From this value on, a transaction's lock time is a Unix time in seconds; below it, a block height. */
private const val LOCK_TIME_THRESHOLD = 500_000_000L

/**
 * A transaction's lock time as the review shows it, in English (US) and UTC whatever the phone's
 * settings. Null for 0, which locks nothing. Every final sequence makes a nonzero value inactive.
 */
internal fun lockTimeText(lockTime: Long, sequences: List<Long>): String? {
    val text = when {
        lockTime == 0L -> return null
        lockTime < LOCK_TIME_THRESHOLD -> String.format(Locale.US, "Block %,d", lockTime)
        else -> SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(lockTime * 1000))
    }
    return if (sequences.all { it == 0xffffffffL }) "$text (not in force)" else text
}

/** A non-default sequence, with its BIP-68 delay only when version 2 or later enables it. */
internal fun sequenceText(version: Long, sequence: Long): String? {
    if (sequence == 0xfffffffdL) return null
    val text = "sequence 0x${sequence.toULong().toString(16)}"
    if (version < 2 || sequence and 0x80000000L != 0L) return text
    val value = sequence and 0xffffL
    if (value == 0L) return text
    val delay = if (sequence and 0x00400000L != 0L) {
        "${String.format(Locale.US, "%,d", value * 512)} seconds"
    } else {
        "${String.format(Locale.US, "%,d", value)} block${if (value == 1L) "" else "s"}"
    }
    return "$text; relative lock: $delay"
}

/** The review warns when the fee is more than this percentage of what is sent. */
internal const val FEE_SHARE_LIMIT_PERCENT = 10L

/** The review warns when the fee rate is more than this many sats per vbyte. */
internal const val FEE_RATE_LIMIT = 1_000L

/**
 * A limit an unusually high fee crosses, for the review's red warning in the fee section. Signing
 * stays allowed: the warning is there so a fee that drains the coins to miners is not signed
 * unread.
 *
 * One can be made only for amounts within 21 million BTC and a size above zero.
 */
sealed interface FeeWarning {
    /**
     * [fee] is more than [FEE_SHARE_LIMIT_PERCENT]% of [base]: what is sent ("Sending"), or, when
     * nothing leaves the wallet ([ofOutputs]), the total of the outputs.
     */
    data class Share(val fee: Long, val base: Long, val ofOutputs: Boolean) : FeeWarning {
        init {
            require(fee in MONEY && base in MONEY) { "A fee warning for amounts out of range" }
        }
    }

    /** [fee] is more than [FEE_RATE_LIMIT] sats for each of the transaction's [virtualSize] vbytes. */
    data class Rate(val fee: Long, val virtualSize: Int) : FeeWarning {
        init {
            require(fee in MONEY && virtualSize > 0) { "A fee warning for amounts out of range" }
        }
    }
}

/**
 * The amounts a [FeeWarning] is made for, which are all [feeWarnings] makes one of: within them
 * `base * 10` and `1000 * virtualSize` can't overflow in [text], and no rate divides by zero.
 */
private val MONEY = 0..Satoshi.MAX_MONEY.sat

/**
 * The limits the fee of [details] crosses, given [sending], what the review shows as "Sending"
 * ([sendingTotal]); none when it crosses neither, nor when the fee is unknown or out of range,
 * which the fee section already says.
 *
 * Decided in whole numbers: the fee and the amounts it is compared with are within 21 million BTC
 * (2.1 * 10^15 sats), so `fee * 100`, `base * 10` and `1000 * virtualSize` cannot overflow.
 */
internal fun feeWarnings(details: PsbtDetails, sending: Long?): List<FeeWarning> {
    val fee = details.fee ?: return emptyList()
    val maxMoney = Satoshi.MAX_MONEY.sat
    if (fee !in 1..maxMoney || sending == null || sending !in 0..maxMoney) return emptyList()
    val ofOutputs = sending == 0L
    val base = if (ofOutputs) moneyTotal(details.outputs.map { it.value }) else sending
    val virtualSize = details.virtualSize
    return buildList {
        if (base != null && fee * 100 > base * FEE_SHARE_LIMIT_PERCENT) add(FeeWarning.Share(fee, base, ofOutputs))
        if (virtualSize != null && virtualSize > 0 && fee > FEE_RATE_LIMIT * virtualSize) add(FeeWarning.Rate(fee, virtualSize))
    }
}

/**
 * What the review says in red for this warning: the limit crossed and by how much, in sats or BTC
 * as [showInSats]. Neither number reads as within the limit: the share and the rate are rounded
 * up at their last digit, so a fee just over 10% reads "10.1%" and a rate just over 1,000 sats/vB
 * "1,000.01". "By how much" is exact, in whole sats: for the share, how far the fee is above the
 * largest fee the limit allows (10% of the base, rounded down to a whole sat, as a fee is), which
 * the sentence says; for the rate, how far it is above 1,000 sats for each vbyte.
 */
fun FeeWarning.text(showInSats: Boolean): String = when (this) {
    is FeeWarning.Share -> {
        // The largest fee the limit allows, in whole sats: 10% of the base, rounded down
        val over = formatAmount(fee - base * FEE_SHARE_LIMIT_PERCENT / 100, showInSats)
        if (base == 0L) {
            "The outputs pay nothing, so the whole fee is over the $FEE_SHARE_LIMIT_PERCENT% limit, by $over."
        } else {
            val of = if (ofOutputs) "the total of the outputs" else "the amount sent"
            "The fee is ${percent(fee, base)} of $of, $over more than the $FEE_SHARE_LIMIT_PERCENT% limit allows."
        }
    }
    is FeeWarning.Rate -> {
        val over = formatAmount(fee - FEE_RATE_LIMIT * virtualSize, showInSats)
        "The fee rate is ${feeRate(fee, virtualSize)}, over the " +
            "${String.format(Locale.US, "%,d", FEE_RATE_LIMIT)} sats/vB limit by $over."
    }
}

/** [part] as a percentage of [whole], to a tenth, rounded up: "25.3%", "1,234.5%". */
private fun percent(part: Long, whole: Long): String {
    val share = BigDecimal.valueOf(part).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(whole), 1, RoundingMode.CEILING)
    return String.format(Locale.US, "%,.1f%%", share)
}
