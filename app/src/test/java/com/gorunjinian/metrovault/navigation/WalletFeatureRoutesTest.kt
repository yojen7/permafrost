package com.gorunjinian.metrovault.navigation

import com.gorunjinian.metrovault.data.model.WalletFeature
import com.gorunjinian.metrovault.data.model.WalletKind
import com.gorunjinian.metrovault.data.model.WalletProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pins where each wallet feature leads. Wallet Details and the wallet-card shortcuts both go
 * through [routeFor], so these are the destinations either entry point reaches.
 */
class WalletFeatureRoutesTest {

    private val singleSig = WalletProfile(WalletKind.SINGLE_SIG, isStateless = false)
    private val multisig = WalletProfile(WalletKind.MULTISIG, isStateless = false)
    private val statelessSingleSig = WalletProfile(WalletKind.SINGLE_SIG, isStateless = true)

    /** Features acted on inside a screen rather than opened from Wallet Details or a shortcut. */
    private val notDestinations = setOf(
        WalletFeature.DELETE,
        WalletFeature.COORDINATOR_EXPORT,
        WalletFeature.ACCOUNT_KEYS_AND_DESCRIPTORS,
        WalletFeature.SEED_PHRASE,
        // Its shortcut opens a dialog on the wallet card, not a screen
        WalletFeature.PASSPHRASE,
    )

    @Test
    fun `every wallet views its address list`() {
        assertEquals(Screen.Addresses.createRoute(), WalletFeature.VIEW_ADDRESSES.routeFor(statelessSingleSig))
        assertEquals(Screen.Addresses.createRoute(), WalletFeature.VIEW_ADDRESSES.routeFor(singleSig))
        assertEquals(Screen.Addresses.createRoute(), WalletFeature.VIEW_ADDRESSES.routeFor(multisig))
    }

    @Test
    fun `multisig wallets export from their own screen`() {
        assertEquals(Screen.ExportMultiSig.route, WalletFeature.EXPORT.routeFor(multisig))
        assertEquals(Screen.ExportOptions.route, WalletFeature.EXPORT.routeFor(singleSig))
    }

    @Test
    fun `an unsupported feature has no route`() {
        assertNull(WalletFeature.SIGN_MESSAGE.routeFor(multisig))
        assertNull(WalletFeature.DIFFERENT_ACCOUNTS.routeFor(statelessSingleSig))
    }

    @Test
    fun `every supported destination resolves to a route`() {
        for (profile in listOf(singleSig, multisig, statelessSingleSig)) {
            for (feature in WalletFeature.entries) {
                val route = feature.routeFor(profile)
                if (feature in notDestinations || !profile.supports(feature)) {
                    assertNull("$feature on $profile", route)
                } else {
                    assertNotNull("$feature on $profile", route)
                }
            }
        }
    }
}
