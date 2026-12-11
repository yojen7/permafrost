package com.gorunjinian.metrovault.navigation

import com.gorunjinian.metrovault.data.model.WalletFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pins where each wallet feature leads. Wallet Details and the wallet-card shortcuts both go
 * through [route], so these are the destinations either entry point reaches.
 */
class WalletFeatureRoutesTest {

    /** Features acted on inside a screen rather than opened from Wallet Details or a shortcut. */
    private val notDestinations = setOf(
        WalletFeature.DELETE,
        WalletFeature.SEED_PHRASE,
        // Its shortcut opens a dialog on the wallet card, not a screen
        WalletFeature.PASSPHRASE,
    )

    @Test
    fun `the wallet views its address list and exports from Export Options`() {
        assertEquals(Screen.Addresses.createRoute(), WalletFeature.VIEW_ADDRESSES.route())
        assertEquals(Screen.ExportOptions.route, WalletFeature.EXPORT.route())
    }

    @Test
    fun `every destination resolves to a route`() {
        for (feature in WalletFeature.entries) {
            if (feature in notDestinations) {
                assertNull("$feature", feature.route())
            } else {
                assertNotNull("$feature", feature.route())
            }
        }
    }
}
