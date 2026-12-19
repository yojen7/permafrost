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
 * screen but Unlock, setup and the two that say no vault can open (key lost, unsupported) may stay
 * on the stack, and no dialog may stay open. A screen left there is drawn again when the window
 * comes back, with whatever it held: seed words typed at import, a transaction under review.
 * Then the move after the session ends, which the lock buttons rely on too.
 *
 * The gate is an allow-list, so a screen added later is removed without a session by construction.
 * What the window shows is checked on a device, not here.
 */
class SessionGateTest {

    private val entryRoutes = setOf(Route.UNLOCK, Route.SETUP_PASSWORD, Route.KEY_LOST, Route.UNSUPPORTED)
    private val secretRoutes = listOf(Route.IMPORT_WALLET, Route.SCAN_PSBT, Route.ADDRESS_DETAIL)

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
        // A session that ended and one that opened before the gate ran (a port review): the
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
    fun `with a session the screens stay`() {
        val home = TestScreen(Route.HOME)
        stack.resetTo(home)
        for (route in secretRoutes) stack.push(TestScreen(route))
        assertEquals(1 + secretRoutes.size, stack.depth)
        assertEquals(secretRoutes.last(), stack.top?.route)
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

    @Test
    fun `a lock on a screen that needs a session moves to unlock`() {
        for (route in secretRoutes + Route.HOME) {
            assertEquals("$route", Route.UNLOCK, moveAfterSessionEnd(Route.UNLOCK, route))
        }
        // The gate has left nothing on display
        assertEquals(Route.UNLOCK, moveAfterSessionEnd(Route.UNLOCK, null))
    }

    @Test
    fun `a lock from inside the app keeps the unlock screen it opened`() {
        // The lock buttons open Unlock themselves; a second one would only replace it
        assertNull(moveAfterSessionEnd(Route.UNLOCK, Route.UNLOCK))
    }

    @Test
    fun `a lock from inside the app that leaves no vault still moves to setup`() {
        // The lock buttons open Unlock themselves
        assertEquals(Route.SETUP_PASSWORD, moveAfterSessionEnd(Route.SETUP_PASSWORD, Route.UNLOCK))
    }

    @Test
    fun `nothing moves when the right screen is on display already`() {
        assertNull(moveAfterSessionEnd(Route.SETUP_PASSWORD, Route.SETUP_PASSWORD))
        // The unsupported screen, whatever its reason
        assertNull(moveAfterSessionEnd(Route.UNSUPPORTED, Route.UNSUPPORTED))
        assertEquals(Route.SETUP_PASSWORD, moveAfterSessionEnd(Route.SETUP_PASSWORD, Route.UNSUPPORTED))
    }
}
