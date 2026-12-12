package com.gorunjinian.metrovault.feature.transaction

import com.gorunjinian.metrovault.feature.transaction.components.formatAmount
import com.gorunjinian.metrovault.feature.transaction.components.formatFeeRate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * How the review writes an amount, in sats and in BTC, and a fee rate: as English (US) writes them,
 * whatever the phone's region. The English (US) amounts were pinned before the formatting stopped
 * following the phone's region, so the change is seen not to alter what English (US) shows.
 */
class AmountFormatTest {

    private val saved = Locale.getDefault()

    @After
    fun restoreLocale() = Locale.setDefault(saved)

    /** Amount in sats, as sats and as BTC. */
    private val englishUs = listOf(
        Triple(0L, "0 sats", "0 BTC"),
        Triple(1L, "1 sats", "0.00000001 BTC"),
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
    fun feeRatesReadAsInEnglishUsEverywhere() {
        for (locale in listOf(Locale.US, Locale.GERMANY, Locale.FRANCE, Locale.forLanguageTag("ar-EG"))) {
            Locale.setDefault(locale)
            assertEquals("$locale", "1.00 sats/vB", formatFeeRate(141.0 / 141))
            assertEquals("$locale", "2.50 sats/vB", formatFeeRate(352.5 / 141))
            assertEquals("$locale", "12.35 sats/vB", formatFeeRate(12.3456))
            assertEquals("$locale", "0.33 sats/vB", formatFeeRate(1.0 / 3))
            assertEquals("$locale", "999.99 sats/vB", formatFeeRate(999.99))
            // Grouped from 1,000 on, as amounts are: only a fee the review warns about is that high
            assertEquals("$locale", "1,520.50 sats/vB", formatFeeRate(1_520.5))
        }
    }
}
