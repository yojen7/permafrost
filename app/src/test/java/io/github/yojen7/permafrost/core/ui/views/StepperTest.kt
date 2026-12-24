package io.github.yojen7.permafrost.core.ui.views

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where a stepper's minus and plus go ([nextNumber]); they are off where that is nowhere. */
class StepperTest {

    @Test
    fun `minus and plus go one number on, from 0 to 99`() {
        assertEquals(4, nextNumber(5, -1, emptyList()))
        assertEquals(6, nextNumber(5, 1, emptyList()))
        assertNull(nextNumber(0, -1, emptyList()))
        assertNull(nextNumber(99, 1, emptyList()))
    }

    @Test
    fun `they go past the numbers that are taken, and are off when only such are left`() {
        val taken = listOf(0, 1, 3, 4, 99)
        assertEquals(5, nextNumber(2, 1, taken))
        assertNull(nextNumber(2, -1, taken))
        assertEquals(2, nextNumber(5, -1, taken))
        assertNull(nextNumber(98, 1, taken))
        // From a taken number that was typed
        assertEquals(2, nextNumber(3, -1, taken))
        assertEquals(5, nextNumber(3, 1, taken))
    }

    @Test
    fun `an empty field stands before 0`() {
        assertEquals(0, nextNumber(null, 1, emptyList()))
        assertEquals(2, nextNumber(null, 1, listOf(0, 1)))
        assertNull(nextNumber(null, -1, emptyList()))
    }
}
