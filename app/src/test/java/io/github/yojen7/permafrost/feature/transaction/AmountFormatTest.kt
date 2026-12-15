package io.github.yojen7.permafrost.feature.transaction

import io.github.yojen7.permafrost.feature.transaction.components.formatAmount
import io.github.yojen7.permafrost.feature.transaction.components.formatFeeRate
import io.github.yojen7.permafrost.feature.transaction.components.formatVirtualSize
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * How the review writes an amount, in sats and in BTC, and a fee rate: as English (US) writes them,
 * whatever the phone's region. The English (US) amounts were pinned before the formatting stopped
 * following the phone's region, so the change is seen not to alter what English (US) shows; since
 * then only one has changed, "1 sat" for "1 sats".
 */
class AmountFormatTest {

    private val saved = Locale.getDefault()

    @After
    fun restoreLocale() = Locale.setDefault(saved)

    /** Amount in sats, as sats and as BTC. */
    private val englishUs = listOf(
        Triple(0L, "0 sats", "0 BTC"),
        Triple(1L, "1 sat", "0.00000001 BTC"),
        Triple(10L, "10 sats", "0.0000001 BTC"),
        Triple(141L, "141 sats", "0.00000141 BTC"),
        Triple(1_000L, "1,000 sats", "0.00001 BTC"),
        Triple(29_859L, "29,859 sats", "0.00029859 BTC"),
        Triple(70_000L, "70,000 sats", "0.0007 BTC"),
        Triple(100_000L, "100,000 sats", "0.001 BTC"),
        Triple(12_345_678L, "12,345,678 sats", "0.12345678 BTC"),
        Triple(50_000_000L, "50,000,000 sats", "0.5 BTC"),
        Triple(100_000_000L, "100,000,000 sats", "1 BTC"),
        Triple(100_000_001L, "100,000,001 sats", "1.00000001 BTC"),
        Triple(150_000_000L, "150,000,000 sats", "1.5 BTC"),
        Triple(1_000_000_000L, "1,000,000,000 sats", "10 BTC"),
        Triple(123_456_789_000L, "123,456,789,000 sats", "1234.56789 BTC"),
        // The supply cap, and 21 million BTC
        Triple(2_099_999_997_690_000L, "2,099,999,997,690,000 sats", "20999999.9769 BTC"),
        Triple(2_100_000_000_000_000L, "2,100,000,000,000,000 sats", "21000000 BTC"),
        // An amount below zero is no amount, but it is written as one
        Triple(-1L, "-1 sats", "-0.00000001 BTC"),
        Triple(-150_000_000L, "-150,000,000 sats", "-1.5 BTC"),
    )

    private fun assertEnglishUsAmounts(locale: Locale) {
        Locale.setDefault(locale)
        for ((sats, inSats, inBtc) in englishUs) {
            assertEquals("$locale", inSats, formatAmount(sats, showInSats = true))
            assertEquals("$locale", inBtc, formatAmount(sats, showInSats = false))
        }
    }

    @Test
    fun amountsReadAsTheyDoInEnglishUs() = assertEnglishUsAmounts(Locale.US)

    @Test
    fun aGermanPhoneShowsTheSameAmounts() {
        // German groups with a point and writes decimals after a comma: "1.234 sats", "1,5 BTC"
        assertEnglishUsAmounts(Locale.GERMANY)
    }

    @Test
    fun aFrenchPhoneShowsTheSameAmounts() {
        // French groups with a narrow no-break space and writes decimals after a comma
        assertEnglishUsAmounts(Locale.FRANCE)
    }

    @Test
    fun aPhoneWithOtherDigitsShowsTheSameAmounts() {
        // Egyptian Arabic writes Arabic-Indic digits
        assertEnglishUsAmounts(Locale.forLanguageTag("ar-EG"))
    }

    @Test
    fun amountsTooLargeForADoubleAreExact() {
        // The largest amounts a Long holds, far past 21 million BTC: worked out in whole numbers,
        // not through a Double, which keeps only about 16 digits
        for (locale in listOf(Locale.US, Locale.GERMANY)) {
            Locale.setDefault(locale)
            assertEquals("92233720368.54775807 BTC", formatAmount(Long.MAX_VALUE, showInSats = false))
            assertEquals("-92233720368.54775808 BTC", formatAmount(Long.MIN_VALUE, showInSats = false))
            assertEquals("9,223,372,036,854,775,807 sats", formatAmount(Long.MAX_VALUE, showInSats = true))
        }
    }

    @Test
    fun oneSatIsSingularAndNoOtherAmountChanged() {
        assertEquals("1 sat", formatAmount(1, showInSats = true))
        assertEquals("-1 sats", formatAmount(-1, showInSats = true))
        assertEquals("0 sats", formatAmount(0, showInSats = true))
        assertEquals("2 sats", formatAmount(2, showInSats = true))
        assertEquals("1,001 sats", formatAmount(1_001, showInSats = true))
    }

    @Test
    fun feeRatesReadAsInEnglishUsEverywhere() {
        for (locale in listOf(Locale.US, Locale.GERMANY, Locale.FRANCE, Locale.forLanguageTag("ar-EG"))) {
            Locale.setDefault(locale)
            assertEquals("$locale", "1.00 sats/vB", formatFeeRate(141, 141))
            assertEquals("$locale", "2.50 sats/vB", formatFeeRate(705, 282))
            assertEquals("$locale", "12.35 sats/vB", formatFeeRate(123_456, 10_000))
            assertEquals("$locale", "999.99 sats/vB", formatFeeRate(99_999, 100))
            // Grouped from 1,000 on, as amounts are: only a fee the review warns about is that high
            assertEquals("$locale", "1,520.50 sats/vB", formatFeeRate(152_050, 100))
        }
    }

    @Test
    fun aFeeRateIsRoundedUpNeverDown() {
        // A rate is never shown lower than it is: 1/3 reads 0.34 (it read 0.33, rounded half up)
        assertEquals("0.34 sats/vB", formatFeeRate(1, 3))
        assertEquals("0.01 sats/vB", formatFeeRate(1, 1_000))
        // Just over the 1,000 sats/vB the review warns at: never "1,000.00"
        assertEquals("1,000.01 sats/vB", formatFeeRate(141_001, 141))
        assertEquals("1,000.01 sats/vB", formatFeeRate(1_000_000_001, 1_000_000))
        assertEquals("1,000.00 sats/vB", formatFeeRate(141_000, 141))
        // Exact in decimal: 110 / 100 is 1.10, where a Double rounded up would give 1.11
        assertEquals("1.10 sats/vB", formatFeeRate(110, 100))
        // The largest fee over one vbyte, and a fee below 0 (never signed): rounded towards +infinity
        assertEquals("2,100,000,000,000,000.00 sats/vB", formatFeeRate(2_100_000_000_000_000, 1))
        assertEquals("-0.33 sats/vB", formatFeeRate(-1, 3))
    }

    @Test
    fun sizesAreGroupedAsAmountsAreEverywhere() {
        for (locale in listOf(Locale.US, Locale.GERMANY, Locale.FRANCE, Locale.forLanguageTag("ar-EG"))) {
            Locale.setDefault(locale)
            assertEquals("$locale", "141 vBytes", formatVirtualSize(141))
            assertEquals("$locale", "999 vBytes", formatVirtualSize(999))
            // It read "1234 vBytes"
            assertEquals("$locale", "1,234 vBytes", formatVirtualSize(1_234))
            assertEquals("$locale", "100,000 vBytes", formatVirtualSize(100_000))
        }
    }
}
