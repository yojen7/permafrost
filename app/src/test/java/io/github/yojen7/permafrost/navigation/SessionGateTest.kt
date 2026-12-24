package io.github.yojen7.permafrost.navigation

import android.content.Context
import android.view.View
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.storage.Vault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The session gate of the screen stack: once the session has ended, which every pause does, no
 * screen but Unlock, setup, the two that say no vault can open (key lost, unsupported) and About may
 * stay on the stack, and no dialog may stay open. A screen left there is drawn again when the window
 * comes back, with whatever it held: seed words typed at import, a transaction under review.
 *
 * The gate is an allow-list, so a screen added later is removed without a session by construction.
 * What the window shows is checked on a device, not here.
 */
class SessionGateTest {

    private val entryRoutes = setOf(Route.UNLOCK, Route.SETUP_PASSWORD, Route.KEY_LOST, Route.UNSUPPORTED)
    private val secretRoutes = listOf(Route.IMPORT_WALLET, Route.SCAN_PSBT, Route.ADDRESS_DETAIL, Route.CHANGE_PASSWORD)

    private var sessionActive = true
    private val displayed = ArrayList<Screen?>()
    private val stack = ScreenStack(sessionActive = { sessionActive }, display = { displayed += it })

    private class TestScreen(route: Route) : Screen(route) {
        val events = ArrayList<String>()
        override fun createView(context: Context): View = error("no view in a JVM test")
        override fun onShow() { events += "show" }
        override fun onHide() { events += "hide" }
        override fun onRemoved() { events += "removed" }
    }

    @Test
    fun `only unlock, setup, key lost and unsupported open without a session`() {
        assertEquals(entryRoutes, Route.entries.filter { it.opensSession }.toSet())
    }

    @Test
    fun `those four and About are all that stays without a session`() {
        assertEquals(entryRoutes + Route.ABOUT, Route.entries.filter { it.staysWithoutSession }.toSet())
    }

    @Test
    fun `About opens over each of the four without a session, stays when the app is left, and leads back`() {
        sessionActive = false
        for (route in entryRoutes) {
            val entry = TestScreen(route)
            val about = TestScreen(Route.ABOUT)
            stack.resetTo(entry)
            stack.push(about)
            stack.endSession()
            stack.pause()
            assertSame("$route", about, stack.top)

            assertTrue(stack.back())
            assertSame("$route", entry, stack.top)
            assertEquals(listOf("show", "hide", "removed"), about.events)
        }
    }

    @Test
    fun `when a session ends under About every other screen goes at once, and the app ends on unlock`() {
        for (route in Route.entries - entryRoutes - Route.ABOUT) {
            val secret = TestScreen(route)
            val about = TestScreen(Route.ABOUT)
            sessionActive = true
            stack.resetTo(secret)
            stack.push(about)

            sessionActive = false
            stack.endSession()
            assertEquals("$route", "removed", secret.events.last())
            assertEquals("$route", 1, stack.depth)

            // As MainActivity does once it has read the vault's status
            val unlock = TestScreen(Route.UNLOCK)
            stack.enter(entryFor(Vault.Status.Ready)) { unlock }
            assertSame("$route", unlock, stack.top)
            assertEquals("$route", 1, stack.depth)
            assertEquals("$route", "removed", about.events.last())
        }
    }

    @Test
    fun `the screen for the vault's status is left as it is when it is on display`() {
        val unlock = TestScreen(Route.UNLOCK)
        stack.resetTo(unlock)
        stack.enter(Entry(Route.UNLOCK)) { error("made for nothing") }
        assertSame(unlock, stack.top)
        assertEquals(listOf("show"), unlock.events)
    }

    @Test
    fun `each vault status has its screen`() {
        assertEquals(Entry(Route.UNLOCK), entryFor(Vault.Status.Ready))
        assertEquals(Entry(Route.SETUP_PASSWORD), entryFor(Vault.Status.Fresh))
        assertEquals(Entry(Route.KEY_LOST), entryFor(Vault.Status.KeyLost))
        assertEquals(
            Entry(Route.UNSUPPORTED, UnsupportedReason.NO_SCREEN_LOCK),
            entryFor(Vault.Status.Unsupported(UnsupportedReason.NO_SCREEN_LOCK))
        )
    }

    @Test
    fun `the end of the session removes every screen that needs one, at once`() {
        for (route in secretRoutes) {
            val home = TestScreen(Route.HOME)
            val secret = TestScreen(route)
            sessionActive = true
            stack.resetTo(home)
            stack.push(secret)

            sessionActive = false
            stack.endSession()

            assertEquals("$route", 0, stack.depth)
            assertNull("$route", stack.top)
            assertNull("nothing is on display", displayed.last())
            assertEquals("$route", listOf("show", "hide", "removed"), secret.events)
            assertEquals("the covered screen goes too", "removed", home.events.last())
        }
    }

    @Test
    fun `the end of a session removes its screens even when another has opened since`() {
        // A session that ended and one that opened before the gate ran: the
        // screens on the stack are the one that ended; the new session's come after the gate
        val home = TestScreen(Route.HOME)
        val secret = TestScreen(Route.IMPORT_WALLET)
        stack.resetTo(home)
        stack.push(secret)
        sessionActive = true

        stack.endSession()

        assertEquals(0, stack.depth)
        assertEquals(listOf("show", "hide", "removed"), secret.events)
        assertEquals("removed", home.events.last())
    }

    @Test
    fun `the end of the session dismisses every open dialog before any screen is told`() {
        val order = ArrayList<String>()
        val screen = object : Screen(Route.SCAN_PSBT) {
            override fun createView(context: Context): View = error("no view in a JVM test")
            override fun onRemoved() { order += "screen removed" }
        }
        stack.resetTo(screen)
        stack.dialogs.add { order += "first dialog dismissed" }
        stack.dialogs.add { order += "second dialog dismissed" }

        sessionActive = false
        stack.endSession()

        // None is left in the registry to be dismissed again
        stack.dialogs.dismissAll()
        assertEquals(listOf("first dialog dismissed", "second dialog dismissed", "screen removed"), order)
    }

    @Test
    fun `a dialog on unlock or setup is dismissed too, and the screen stays`() {
        for (route in listOf(Route.UNLOCK, Route.SETUP_PASSWORD)) {
            sessionActive = false
            val screen = TestScreen(route)
            stack.resetTo(screen)
            var dismissed = false
            stack.dialogs.add { dismissed = true }

            stack.endSession()

            assertTrue("$route", dismissed)
            // A wipe after failed attempts must not take the unlock screen away
            assertSame("$route", screen, stack.top)
            assertEquals("$route", listOf("show"), screen.events)
        }
    }

    @Test
    fun `leaving the foreground closes the gate, after the screen on display is told`() {
        val order = ArrayList<String>()
        val screen = object : Screen(Route.SCAN_PSBT) {
            override fun createView(context: Context): View = error("no view in a JVM test")
            override fun onPause() { order += "paused" }
            override fun onRemoved() { order += "removed" }
        }
        stack.resetTo(screen)
        stack.dialogs.add { order += "dialog dismissed" }

        // As MainActivity.onPause: the session is ended first
        sessionActive = false
        stack.pause()

        assertEquals(listOf("paused", "dialog dismissed", "removed"), order)
        assertNull(stack.top)
    }

    @Test
    fun `leaving the foreground closes the gate even if sessionActive still reports true`() {
        val home = TestScreen(Route.HOME)
        val secret = TestScreen(Route.IMPORT_WALLET)
        sessionActive = true
        stack.resetTo(home)
        stack.push(secret)
        var dismissed = false
        stack.dialogs.add { dismissed = true }

        // Even with a stale sessionActive == true, pause closes the gate unconditionally
        stack.pause()

        assertTrue(dismissed)
        assertEquals(0, stack.depth)
        assertNull(stack.top)
        assertNull(displayed.last())
        assertEquals(listOf("show", "hide", "removed"), secret.events)
        assertEquals("removed", home.events.last())
    }

    @Test
    fun `without a session a screen that needs one can't be put up`() {
        sessionActive = false
        val unlock = TestScreen(Route.UNLOCK)
        stack.resetTo(unlock)
        for (route in secretRoutes + Route.HOME) {
            val screen = TestScreen(route)
            stack.push(screen)
            assertSame("$route", unlock, stack.top)
            assertEquals("$route was never shown", listOf("removed"), screen.events)
        }
        // An unlock that lost the race with a lock: Home is refused, and nothing is left on display
        stack.resetTo(TestScreen(Route.HOME))
        assertNull(stack.top)
        assertNull(displayed.last())
    }

    @Test
    fun `ending the session twice changes nothing more`() {
        val unlock = TestScreen(Route.UNLOCK)
        sessionActive = false
        stack.resetTo(unlock)
        val shown = displayed.size
        stack.endSession()
        stack.endSession()
        assertSame(unlock, stack.top)
        assertEquals(shown, displayed.size)
    }
}
