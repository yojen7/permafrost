package io.github.yojen7.permafrost.core.ui.views

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The arithmetic of the seed chips' columns ([ChipGrid]), with the sizes of real screens in px. */
class ChipGridTest {

    // The widest chip is 124 dp: 8 dp of padding at the left, "24" and 8 letters (10 characters of
    // 9.6 dp at 16 sp), 8 dp between number and word, and 12 dp of padding at the right. The page
    // leaves a width of the screen's less 2 x 20 dp margin and 2 x 8 dp of the word area's padding.
    private fun px(dp: Double, dpi: Int) = Math.round(dp * dpi / 160).toInt()
    private fun cell(dpi: Int) = px(124.0, dpi)
    private fun room(widthPx: Int, dpi: Int) = widthPx - px(56.0, dpi)
    private val gap = 21
    private val cell = cell(420)

    @Test
    fun `phones of 390 to 443 dp get two columns, three need 444 dp, landscape more, a larger font fewer`() {
        // (screen width in px, dpi, the cell's width in tenths of the usual: 13 for a larger font) to columns
        for ((screen, columns) in listOf(
            Triple(1080, 420, 10) to 2, Triple(1170, 480, 10) to 2,
            Triple(444 * 3, 480, 10) to 3, Triple(443 * 3, 480, 10) to 2, Triple(1344, 480, 10) to 3,
            Triple(2424, 420, 10) to 6, Triple(1344, 480, 13) to 2,
        )) {
            val (width, dpi, tenths) = screen
            assertEquals("$screen", columns, gridColumns(room(width, dpi), cell(dpi) * tenths / 10, px(8.0, dpi)))
        }
        // Two columns fill the width
        val width = room(1344, 480)
        assertEquals((width - px(8.0, 480)) / 2, gridColumnWidth(width, 2, px(8.0, 480)))
    }

    @Test
    fun `the columns together never pass the width and the gaps are exact`() {
        for (width in 100..2400 step 7) for (cell in listOf(300, 461, 560)) {
            val columns = gridColumns(width, cell, gap)
            val each = gridColumnWidth(width, columns, gap)
            assertTrue(columns >= 1)
            assertTrue("$width", columns * each + (columns - 1) * gap <= width)
            // The most that fit: one more would not
            assertTrue(columns == 1 || each >= cell)
            assertTrue((columns + 1) * cell + columns * gap > width)
        }
    }

    @Test
    fun `a width below one cell still gets one column of the whole width`() {
        assertEquals(1, gridColumns(200, cell, gap))
        assertEquals(200, gridColumnWidth(200, 1, gap))
    }

    @Test
    fun `exactly the room for three cells and two gaps is three columns`() {
        assertEquals(3, gridColumns(3 * cell + 2 * gap, cell, gap))
        assertEquals(2, gridColumns(3 * cell + 2 * gap - 1, cell, gap))
        assertEquals(cell, gridColumnWidth(3 * cell + 2 * gap, 3, gap))
    }
}
