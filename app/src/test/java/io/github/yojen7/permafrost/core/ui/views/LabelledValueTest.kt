package io.github.yojen7.permafrost.core.ui.views

import org.junit.Assert.assertEquals
import org.junit.Test

/** The size of an amount ([amountSize]), which is never broken in two. */
class LabelledValueTest {

    /** The size of an amount of [letters] letters, each as wide as half its size, in a row of 300 px with a label of 100. */
    private fun size(letters: Int) = amountSize(listOf(24f, 20f), room = 300, beside = 200) { (it * letters / 2).toInt() }

    @Test
    fun `an amount takes the first size that fits beside its label`() {
        assertEquals(24f, size(16))
        assertEquals(20f, size(17))
        assertEquals(20f, size(20))
    }

    @Test
    fun `one that doesn't goes under it, large again`() {
        assertEquals(24f, size(21))
        assertEquals(24f, size(25))
        assertEquals(20f, size(26))
        assertEquals(20f, size(30))
    }

    @Test
    fun `one too long for a line of its own is as much smaller as it takes`() {
        assertEquals(19f, size(31))
        assertEquals(12f, size(50))
        // Never without end
        assertEquals(1f, amountSize(listOf(24f), room = 0, beside = -100) { 5 })
    }
}
