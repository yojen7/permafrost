package com.gorunjinian.metrovault.navigation

import com.gorunjinian.metrovault.data.model.WalletFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pins where each wallet feature leads from Wallet Details, which goes through [route].
 */
class WalletFeatureRoutesTest {

    /** Features acted on inside a screen rather than opened from Wallet Details. */
    private val notDestinations = setOf(
        WalletFeature.DELETE,
    )

    @Test
    fun `the wallet views its address list and exports its descriptor`() {
        assertEquals(Route.ADDRESSES, WalletFeature.VIEW_ADDRESSES.route())
        assertEquals(Route.DESCRIPTORS, WalletFeature.EXPORT.route())
    }

    @Test
    fun `every destination resolves to a screen that needs a session`() {
        for (feature in WalletFeature.entries) {
            if (feature in notDestinations) {
                assertNull("$feature", feature.route())
            } else {
                assertNotNull("$feature", feature.route())
                assertFalse("$feature", feature.route()!!.opensSession)
            }
        }
    }
}
