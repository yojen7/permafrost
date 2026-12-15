package io.github.yojen7.permafrost.navigation

import android.content.Context
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The screen stack: arguments, push and pop, reset, Back. The session gate is in [SessionGateTest].
 */
class ScreenStackTest {

    private val log = ArrayList<String>()
    private val stack = ScreenStack(sessionActive = { true }, display = { log += "display ${it?.name()}" })

    private fun Screen.name() = (this as Named).name

    private interface Named { val name: String }

    private open inner class TestScreen(route: Route, override val name: String = route.name) : Screen(route), Named {
        override fun createView(context: Context): View = error("no view in a JVM test")
        override fun onShow() { log += "show $name" }
        override fun onHide() { log += "hide $name" }
        override fun onResume() { log += "resume $name" }
        override fun onPause() { log += "pause $name" }
        override fun onRemoved() { log += "removed $name" }
    }

    /** A screen with arguments: they are its constructor's. */
    private inner class AddressScreen(val address: String, val index: Int, val isChange: Boolean) :
        TestScreen(Route.ADDRESS_DETAIL, "address $index")

    @Test
    fun `a screen keeps the arguments it was made with`() {
        stack.resetTo(TestScreen(Route.HOME))
        stack.push(AddressScreen("tb1qexample", 7, isChange = true))
        stack.push(AddressScreen("tb1qother", 8, isChange = false))

        val top = stack.top as AddressScreen
        assertEquals(Triple("tb1qother", 8, false), Triple(top.address, top.index, top.isChange))
        stack.pop()
        val under = stack.top as AddressScreen
        assertEquals(Triple("tb1qexample", 7, true), Triple(under.address, under.index, under.isChange))
    }

    @Test
    fun `a pushed screen covers the one under it, which stays on the stack`() {
        val home = TestScreen(Route.HOME)
        stack.resetTo(home)
        log.clear()

        stack.push(TestScreen(Route.ABOUT))

        assertEquals(listOf("hide HOME", "display ABOUT", "show ABOUT"), log)
        assertEquals(2, stack.depth)
    }

    @Test
    fun `pop leaves the top screen for the same screen object under it`() {
        val home = TestScreen(Route.HOME)
        stack.resetTo(home)
        stack.push(TestScreen(Route.ABOUT))
        log.clear()

        assertTrue(stack.pop())

        assertSame(home, stack.top)
        assertEquals(listOf("hide ABOUT", "removed ABOUT", "display HOME", "show HOME"), log)
    }

    @Test
    fun `the last screen is not popped`() {
        val home = TestScreen(Route.HOME)
        stack.resetTo(home)
        log.clear()

        assertFalse(stack.pop())
        assertFalse("Back is left to the system, which leaves the app", stack.back())

        assertSame(home, stack.top)
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun `reset removes every screen and shows the new one alone`() {
        stack.resetTo(TestScreen(Route.HOME))
        stack.push(TestScreen(Route.WALLET_DETAILS))
        stack.push(TestScreen(Route.ADDRESSES))
        log.clear()

        stack.resetTo(TestScreen(Route.UNLOCK))

        assertEquals(1, stack.depth)
        assertEquals(
            listOf(
                "hide ADDRESSES", "removed HOME", "removed WALLET_DETAILS", "removed ADDRESSES",
                "display UNLOCK", "show UNLOCK"
            ),
            log
        )
    }

    @Test
    fun `back goes to the screen first, and pops when the screen does not use it`() {
        var steps = 2
        val wizard = object : TestScreen(Route.IMPORT_WALLET) {
            // A wizard goes back one step at a time
            override fun onBack(): Boolean = steps > 0 && run { steps--; true }
        }
        stack.resetTo(TestScreen(Route.HOME))
        stack.push(wizard)

        assertTrue(stack.back())
        assertTrue(stack.back())
        assertSame("still on the wizard after two steps back", wizard, stack.top)

        assertTrue(stack.back())
        assertEquals(Route.HOME, stack.top?.route)
        assertFalse(stack.back())
    }

    @Test
    fun `a first screen that wants Back gets it, and says when that changes`() {
        var backChanges = 0
        val stack = ScreenStack(sessionActive = { true }, backChanged = { backChanges++ }, display = {})
        // Setup: Back on its second step returns to the first, and on the first leaves the app
        val setup = object : TestScreen(Route.SETUP_PASSWORD) {
            var step = 1
                set(value) {
                    field = value
                    backChanged()
                }
            override val wantsBack get() = step == 2
            override fun onBack(): Boolean = wantsBack && run { step = 1; true }
        }
        stack.resetTo(setup)
        assertFalse("the first step: Back is the system's", stack.handlesBack)

        setup.step = 2
        assertEquals(1, backChanges)
        assertTrue(stack.handlesBack)

        assertTrue(stack.back())
        assertEquals(1, setup.step)
        assertEquals(2, backChanges)
        assertFalse(stack.handlesBack)
        assertFalse(stack.back())
        assertSame(setup, stack.top)
    }

    @Test
    fun `with a screen under it, Back is the app's whatever the top screen wants`() {
        stack.resetTo(TestScreen(Route.HOME))
        assertFalse(stack.handlesBack)
        stack.push(TestScreen(Route.ABOUT))
        assertTrue(stack.handlesBack)
    }

    @Test
    fun `a screen that is not on display, or has left the stack, changes nothing by wanting Back`() {
        var backChanges = 0
        val stack = ScreenStack(sessionActive = { true }, backChanged = { backChanges++ }, display = {})
        class Wanting(route: Route) : TestScreen(route) {
            fun change() = backChanged()
        }
        val under = Wanting(Route.HOME)
        val top = Wanting(Route.ABOUT)
        stack.resetTo(under)
        stack.push(top)

        under.change()
        assertEquals(0, backChanges)
        top.change()
        assertEquals(1, backChanges)
        stack.pop()
        top.change()
        assertEquals(1, backChanges)
    }

    @Test
    fun `the screen on display is told when the app is in the foreground, and when it leaves`() {
        val home = TestScreen(Route.HOME)
        stack.resetTo(home)
        assertEquals("shown before the activity is resumed", listOf("display HOME", "show HOME"), log)
        log.clear()

        stack.resume()
        stack.push(TestScreen(Route.ABOUT))
        stack.pause()
        // Every pause closes the gate, removing screens that need a session; an entry screen stays
        assertEquals(
            listOf(
                "resume HOME", "hide HOME", "display ABOUT", "show ABOUT", "resume ABOUT",
                "pause ABOUT", "hide ABOUT", "removed HOME", "removed ABOUT", "display null"
            ),
            log
        )

        log.clear()
        stack.resetTo(TestScreen(Route.UNLOCK))
        stack.resume()
        stack.pause()
        stack.resume()
        assertEquals(
            listOf("display UNLOCK", "show UNLOCK", "resume UNLOCK", "pause UNLOCK", "resume UNLOCK"),
            log
        )
    }

    @Test
    fun `a screen under the top one is not told when the top one changes`() {
        val home = TestScreen(Route.HOME)
        stack.resetTo(home)
        stack.push(TestScreen(Route.WALLET_DETAILS))
        log.clear()

        stack.push(TestScreen(Route.ADDRESSES))
        stack.pop()

        assertFalse(log.any { it.endsWith(" HOME") })
    }
}
