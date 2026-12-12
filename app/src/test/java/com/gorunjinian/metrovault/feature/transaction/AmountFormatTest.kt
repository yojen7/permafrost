package com.gorunjinian.metrovault.feature.transaction

import com.gorunjinian.metrovault.feature.transaction.components.formatAmount
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * How the review writes an amount, in sats and in BTC, as it reads on a phone set to English (US):
 * pinned before the formatting stopped following the phone's region, so the change is seen not to
 * alter what English (US) shows.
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

    @Test
    fun amountsReadAsTheyDoInEnglishUs() {
        Locale.setDefault(Locale.US)
        for ((sats, inSats, inBtc) in englishUs) {
            assertEquals(inSats, formatAmount(sats, showInSats = true))
            assertEquals(inBtc, formatAmount(sats, showInSats = false))
        }
    }
}
