package io.github.yojen7.permafrost.feature.transaction

import io.github.yojen7.permafrost.bitcoin.Kat06
import io.github.yojen7.permafrost.bitcoin.readable
import io.github.yojen7.permafrost.bitcoin.review
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtOutput
import io.github.yojen7.permafrost.feature.transaction.components.FeeWarning
import io.github.yojen7.permafrost.feature.transaction.components.feeWarnings
import io.github.yojen7.permafrost.feature.transaction.components.sendingTotal
import io.github.yojen7.permafrost.feature.transaction.components.text
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * The review's fee warning: red, in the fee section, when the fee is over 10% of what is sent
 * (of the outputs' total when nothing leaves the wallet) or over 1,000 sats/vB. It never blocks
 * Sign. Decided at and around both limits, in whole numbers.
 */
class FeeWarningTest {

    private val saved = Locale.getDefault()

    @After
    fun restoreLocale() = Locale.setDefault(saved)

    private val maxMoney = Satoshi.MAX_MONEY.sat

    private fun details(fee: Long?, virtualSize: Int? = 141, outputs: List<Long> = listOf(70_000), amountsInRange: Boolean = true) =
        PsbtDetails(
            inputs = emptyList(),
            outputs = outputs.map { PsbtOutput("tb1q-placeholder", it) },
            fee = fee,
            feeVerified = true,
            amountsInRange = amountsInRange,
            virtualSize = virtualSize,
        )

    private fun share(fee: Long, sending: Long) = feeWarnings(details(fee, virtualSize = 1_000_000), sending)

    // ==================== 10% of what is sent ====================

    @Test
    fun aFeeOfExactlyTenPercentIsNoWarning() {
        assertEquals(emptyList<FeeWarning>(), share(fee = 999, sending = 10_000))
        assertEquals(emptyList<FeeWarning>(), share(fee = 1_000, sending = 10_000))
        assertEquals(listOf(FeeWarning.Share(1_001, 10_000, ofOutputs = false)), share(fee = 1_001, sending = 10_000))
    }

    @Test
    fun aTenthThatIsNoWholeSatIsComparedExactly() {
        // 10% of 10,005 is 1,000.5 sats
        assertEquals(emptyList<FeeWarning>(), share(fee = 1_000, sending = 10_005))
        assertEquals(listOf(FeeWarning.Share(1_001, 10_005, ofOutputs = false)), share(fee = 1_001, sending = 10_005))
    }

    @Test
    fun nothingSentComparesWithTheOutputsTotal() {
        // A self-send: Sending is 0, so the fee is weighed against what the outputs pay
        val outputs = listOf(20_000L, 9_000L)
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(2_900, virtualSize = 1_000_000, outputs = outputs), 0))
        assertEquals(
            listOf(FeeWarning.Share(2_901, 29_000, ofOutputs = true)),
            feeWarnings(details(2_901, virtualSize = 1_000_000, outputs = outputs), 0)
        )
        // Outputs that pay nothing at all: the whole fee is over
        assertEquals(listOf(FeeWarning.Share(500, 0, ofOutputs = true)), feeWarnings(details(500, virtualSize = 1_000_000, outputs = listOf(0)), 0))
    }

    // ==================== 1,000 sats/vB ====================

    @Test
    fun aRateOfExactly1000IsNoWarning() {
        // Sending a lot, so only the rate can cross
        val sending = 100_000_000L
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(140_999), sending))
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(141_000), sending))
        assertEquals(listOf(FeeWarning.Rate(141_001, 141)), feeWarnings(details(141_001), sending))
    }

    @Test
    fun bothLimitsAtOnce() {
        assertEquals(
            listOf(FeeWarning.Share(211_500, 70_000, ofOutputs = false), FeeWarning.Rate(211_500, 141)),
            feeWarnings(details(211_500), 70_000)
        )
    }

    // ==================== No warning ====================

    @Test
    fun kat06HasNoWarning() {
        // 141 sats at 1 sat/vB, 70,000 sent
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(141), 70_000))
    }

    @Test
    fun anUnknownOrImpossibleFeeHasItsOwnTextInstead() {
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(null), 70_000))
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(null, amountsInRange = false), null))
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(50_000), null))
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(0), 0))
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(-5), 70_000))
        // No size (an input that isn't native segwit, refused anyway): no rate to judge
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(150_000, virtualSize = null), 100_000_000))
    }

    @Test
    fun theLargestAmountsDoNotOverflow() {
        assertEquals(
            listOf(FeeWarning.Share(maxMoney, 1, ofOutputs = false), FeeWarning.Rate(maxMoney, Int.MAX_VALUE)),
            feeWarnings(details(maxMoney, virtualSize = Int.MAX_VALUE), 1)
        )
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(maxMoney / 10, virtualSize = null), maxMoney))
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(maxMoney + 1), 1))
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(Long.MAX_VALUE), 1))
        assertEquals(emptyList<FeeWarning>(), feeWarnings(details(1), maxMoney + 1))
    }

    // ==================== What it says ====================

    @Test
    fun itSaysWhichLimitAndByHowMuch() {
        for (locale in listOf(Locale.US, Locale.GERMANY)) {
            Locale.setDefault(locale)
            val (share, rate) = feeWarnings(details(211_500), 70_000)
            // 211,500 / 70,000 is 302.14...%, rounded up
            assertEquals("The fee is 302.2% of the amount sent, 204,500 sats more than the 10% limit allows.", share.text(showInSats = true))
            assertEquals("The fee is 302.2% of the amount sent, 0.002045 BTC more than the 10% limit allows.", share.text(showInSats = false))
            assertEquals("The fee rate is 1,500.00 sats/vB, over the 1,000 sats/vB limit by 70,500 sats.", rate.text(showInSats = true))
        }
        assertEquals(
            "The fee is 10.1% of the amount sent, 1 sat more than the 10% limit allows.",
            FeeWarning.Share(1_001, 10_000, ofOutputs = false).text(showInSats = true)
        )
        assertEquals(
            "The fee is 10.1% of the total of the outputs, 1 sat more than the 10% limit allows.",
            FeeWarning.Share(2_901, 29_000, ofOutputs = true).text(showInSats = true)
        )
        assertEquals(
            "The outputs pay nothing, so the whole fee is over the 10% limit, by 500 sats.",
            FeeWarning.Share(500, 0, ofOutputs = true).text(showInSats = true)
        )
        assertEquals(
            "The fee is 21,000,000,000,000,000.0% of the amount sent, 2,099,999,999,999,999 sats more than the 10% limit allows.",
            FeeWarning.Share(maxMoney, 10, ofOutputs = false).text(showInSats = true)
        )
    }

    @Test
    fun aWarningNeverReadsAsWithinTheLimit() {
        // 10% of 10,005 is 1,000.5 sats, so the largest fee the limit allows is 1,000 sats, and
        // 1,001 is 10.004...% of it: shown 10.1%, 1 sat more than the limit allows
        val (share) = feeWarnings(details(1_001, virtualSize = 1_000_000), 10_005)
        assertEquals("The fee is 10.1% of the amount sent, 1 sat more than the 10% limit allows.", share.text(showInSats = true))
        assertEquals("The fee is 10.1% of the amount sent, 0.00000001 BTC more than the 10% limit allows.", share.text(showInSats = false))

        // 141,001 sats over 141 vB is 1,000.007... sats/vB
        val (rate) = feeWarnings(details(141_001), 100_000_000)
        assertEquals("The fee rate is 1,000.01 sats/vB, over the 1,000 sats/vB limit by 1 sat.", rate.text(showInSats = true))

        // A share of exactly 10.0x% is never written 10.0%, however close
        assertEquals(
            "The fee is 10.1% of the amount sent, 1 sat more than the 10% limit allows.",
            FeeWarning.Share(100_000_001, 1_000_000_000, ofOutputs = false).text(showInSats = true)
        )
    }

    @Test
    fun aKat06CopyThatPaysTheMinersReachesTheReview() {
        // kat-06 with its change cut to 0.0001 BTC: 19,859 sats more go to the fee, and it still signs
        val psbt = Kat06.withOutput(1, Script.pay2wpkh(Kat06.key(1, 0)), Kat06.claim(Kat06.key(1, 0), 1, 0), amount = Satoshi(10_000))
        val readable = Kat06.readable(psbt)
        val details = readable.details
        val sending = sendingTotal(details, Kat06.review(psbt))

        assertEquals(70_000L, sending)
        assertEquals(20_000L, details.fee)
        assertEquals(listOf(FeeWarning.Share(20_000, 70_000, ofOutputs = false)), feeWarnings(details, sending))
        assertEquals(null, readable.refusal)
    }
}
