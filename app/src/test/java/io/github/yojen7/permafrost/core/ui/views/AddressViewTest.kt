package io.github.yojen7.permafrost.core.ui.views

import org.junit.Assert.assertEquals
import org.junit.Test

/** How many groups of an address fit in a row ([groupsInRow]); how they look is checked on the emulator. */
class AddressViewTest {

    /** The groups of [place] in a card on a page [screen] dp wide, with the system's font [scale]d. */
    private fun groups(place: AddressPlace, screen: Float, scale: Float = 1f): Int {
        // A letter of the monospace font is 0.6 of its size wide; 20 dp of margin and 16 of padding at each side
        val letter = place.size * scale * 0.6f
        return groupsInRow(place.groups, (screen - 72).toInt()) { it * letter * 4.6f - letter * 0.6f }
    }

    @Test
    fun `phones hold as many groups as the design has, also the narrow ones`() {
        for (place in AddressPlace.entries) for (screen in listOf(360f, 411.4f, 448f)) {
            assertEquals("$place $screen", place.groups, groups(place, screen))
        }
    }

    @Test
    fun `a larger font takes two groups off a row at a time, so that the colours stay in columns`() {
        assertEquals(4, groups(AddressPlace.PAYMENTS, 411.4f, scale = 1.3f))
        assertEquals(4, groups(AddressPlace.REFUSAL, 411.4f, scale = 1.3f))
        assertEquals(2, groups(AddressPlace.REFUSAL, 411.4f, scale = 2f))
        // Two even where not one would fit
        assertEquals(2, groupsInRow(6, 10) { it * 100f })
    }

    @Test
    fun `a row is full to its last px`() {
        assertEquals(6, groupsInRow(6, 600) { it * 100f })
        assertEquals(4, groupsInRow(6, 599) { it * 100f })
    }
}
