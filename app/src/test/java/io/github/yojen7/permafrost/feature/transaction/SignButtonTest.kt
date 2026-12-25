package io.github.yojen7.permafrost.feature.transaction

import io.github.yojen7.permafrost.feature.transaction.SignButton.State
import io.github.yojen7.permafrost.feature.transaction.SignButton.Tap
import org.junit.Assert.assertEquals
import org.junit.Test

/** When the review's button signs ([SignButton]): times are in ms, and the first frame is at 1,000. */
class SignButtonTest {

    /** The button of a review that goes on below the screen: the end of what there is to check comes into sight at 5,000. */
    private fun reachedAt5000(highFee: Boolean = false) = SignButton(highFee).apply {
        onFrame(endInSight = false, now = 1_000)
        onFrame(endInSight = true, now = 5_000)
    }

    private fun SignButton.pressAndTap(down: Long, up: Long): Tap {
        onPress(down)
        return onTap(up)
    }

    @Test
    fun `a review that fits the screen has Sign from its first frame, which no tap on the page before reaches`() {
        val button = SignButton(highFee = false)
        assertEquals("not before it is drawn", State.MORE, button.state)

        button.onFrame(endInSight = true, now = 1_000)
        assertEquals(State.SIGN, button.state)
        assertEquals(Tap.IS_IGNORED, button.pressAndTap(990, 1_010))
        assertEquals(Tap.IS_IGNORED, button.pressAndTap(1_499, 1_550))
        assertEquals(Tap.SIGNS, button.pressAndTap(1_500, 1_550))
    }

    @Test
    fun `until the end has been in sight a tap only scrolls`() {
        val button = SignButton(highFee = false)
        for (now in 1_000L..60_000L step 1_000) {
            button.onFrame(endInSight = false, now = now)
            assertEquals(State.MORE, button.state)
            assertEquals(Tap.SCROLLS, button.pressAndTap(now, now + 50))
        }
    }

    @Test
    fun `a second quick tap never signs`() {
        val button = SignButton(highFee = false)
        button.onFrame(endInSight = false, now = 1_000)
        assertEquals(Tap.SCROLLS, button.pressAndTap(4_900, 4_990))
        button.onFrame(endInSight = true, now = 5_000)

        assertEquals(State.SIGN, button.state)
        assertEquals(Tap.IS_IGNORED, button.pressAndTap(5_000, 5_050))
        assertEquals(Tap.IS_IGNORED, button.pressAndTap(5_499, 5_499))
        assertEquals("500 ms after it turned", Tap.SIGNS, button.pressAndTap(5_500, 5_560))
    }

    @Test
    fun `a press that began too early doesn't sign, however long it is held`() {
        assertEquals("on Sign, but too soon", Tap.IS_IGNORED, reachedAt5000().pressAndTap(5_100, 9_000))

        // On "More to check", while the page still glides to the end
        val button = SignButton(highFee = false)
        button.onFrame(endInSight = false, now = 1_000)
        button.onPress(4_990)
        button.onFrame(endInSight = true, now = 5_000)
        assertEquals(Tap.IS_IGNORED, button.onTap(9_000))
        assertEquals("the next one does", Tap.SIGNS, button.pressAndTap(9_100, 9_150))
    }

    @Test
    fun `a tap without a finger waits as long and then signs`() {
        val button = reachedAt5000()
        assertEquals(Tap.IS_IGNORED, button.onTap(5_499))
        assertEquals(Tap.SIGNS, button.onTap(5_500))
    }

    @Test
    fun `scrolling back up leaves it Sign, and no later frame makes it wait again`() {
        val button = reachedAt5000()
        button.onFrame(endInSight = false, now = 5_400)
        button.onFrame(endInSight = true, now = 5_450)
        assertEquals(State.SIGN, button.state)
        assertEquals(Tap.SIGNS, button.pressAndTap(5_500, 5_560))
    }

    @Test
    fun `a high fee is on the button once it signs, and not before`() {
        val button = SignButton(highFee = true)
        button.onFrame(endInSight = false, now = 1_000)
        assertEquals(State.MORE, button.state)
        button.onFrame(endInSight = true, now = 5_000)
        assertEquals(State.SIGN_HIGH_FEE, button.state)
        assertEquals("it waits as Sign does", Tap.IS_IGNORED, button.pressAndTap(5_100, 5_150))
        assertEquals(Tap.SIGNS, button.pressAndTap(5_600, 5_650))
    }

    @Test
    fun `while it signs a tap does nothing, and after a failure it can be tapped again`() {
        for (highFee in listOf(false, true)) {
            val button = reachedAt5000(highFee)
            button.isSigning = true
            assertEquals(State.SIGNING, button.state)
            assertEquals(Tap.IS_IGNORED, button.pressAndTap(6_000, 6_050))

            button.isSigning = false
            assertEquals(if (highFee) State.SIGN_HIGH_FEE else State.SIGN, button.state)
            assertEquals(Tap.SIGNS, button.pressAndTap(7_000, 7_050))
        }
    }
}
