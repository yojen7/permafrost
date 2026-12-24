package io.github.yojen7.permafrost.core.ui.views

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The arithmetic of the seed words' cards ([ChipGrid]): how many columns, and which card goes where. */
class ChipGridTest {

    // The widest card of 12 words is 132 dp with the usual font: 10 dp, "24" (18 dp), 8 dp, 92 dp for
    // the widest word at 19 sp, 4 dp. The page leaves the screen's width less 2 x 20 dp of margin and
    // 2 x 10 dp of the word area's padding.
    private fun px(dp: Double, dpi: Int) = Math.round(dp * dpi / 160).toInt()
    private val gap = 21
    private val cell = px(132.0, 420)

    @Test
    fun `the seed words have two columns on any phone, never three, and one in a font too large for two`() {
        // (screen width in dp, the card's width in dp) to columns
        for ((screen, columns) in listOf(
            (411.4 to 132.0) to 2, (360.0 to 132.0) to 2, (443.0 to 132.0) to 2, (800.0 to 132.0) to 2,
            (411.4 to 171.0) to 2, (411.4 to 173.0) to 1, (360.0 to 220.0) to 1,
        )) {
            val room = px(screen.first - 60, 420)
            assertEquals("$screen", columns, gridColumns(room, px(screen.second, 420), px(8.0, 420), most = 2))
        }
    }

    @Test
    fun `the last words have three columns on a phone of 411 dp, fewer where the widest doesn't fit`() {
        assertEquals(3, gridColumns(px(371.4, 420), px(119.0, 420), px(6.0, 420), most = 3))
        assertEquals(2, gridColumns(px(320.0, 480), px(119.0, 480), px(6.0, 480), most = 3))
    }

    @Test
    fun `the columns together never pass the width and the gaps are exact`() {
        for (width in 100..2400 step 7) for (cell in listOf(300, 461, 560)) for (most in 1..4) {
            val columns = gridColumns(width, cell, gap, most)
            val each = gridColumnWidth(width, columns, gap)
            assertTrue(columns in 1..most)
            assertTrue("$width", columns * each + (columns - 1) * gap <= width)
            // The most that fit: one more would not
            assertTrue(columns == 1 || each >= cell)
            assertTrue(columns == most || (columns + 1) * cell + columns * gap > width)
        }
    }

    @Test
    fun `a width below one cell still gets one column of the whole width`() {
        assertEquals(1, gridColumns(200, cell, gap, most = 2))
        assertEquals(200, gridColumnWidth(200, 1, gap))
    }

    @Test
    fun `exactly the room for three cells and two gaps is three columns`() {
        assertEquals(3, gridColumns(3 * cell + 2 * gap, cell, gap, most = 3))
        assertEquals(2, gridColumns(3 * cell + 2 * gap - 1, cell, gap, most = 3))
        assertEquals(cell, gridColumnWidth(3 * cell + 2 * gap, 3, gap))
    }

    /** The numbers on the cards as the grid shows them, row by row; 0 where there is none. */
    private fun shown(count: Int, columns: Int, down: Boolean): List<List<Int>> {
        val rows = List(gridRows(count, columns)) { IntArray(columns) }
        for (i in 0 until count) gridPlace(i, count, columns, down).let { (row, column) ->
            assertEquals("two cards in one place", 0, rows[row][column])
            rows[row][column] = i + 1
        }
        return rows.map { it.toList() }
    }

    @Test
    fun `across, the cards are numbered row by row, and down, column by column`() {
        assertEquals(listOf(1 to 2, 3 to 4, 5 to 6, 7 to 8, 9 to 10, 11 to 12), shown(12, 2, down = false).map { it[0] to it[1] })
        assertEquals(listOf(1 to 7, 2 to 8, 3 to 9, 4 to 10, 5 to 11, 6 to 12), shown(12, 2, down = true).map { it[0] to it[1] })
        assertEquals((1..12).map { it to it + 12 }, shown(24, 2, down = true).map { it[0] to it[1] })
        // An odd number leaves the last place empty either way
        assertEquals(listOf(11, 0), shown(11, 2, down = false).last())
        assertEquals(listOf(6, 0), shown(11, 2, down = true).last())
        assertEquals(listOf(12, 0), shown(23, 2, down = true).last())
        // In one column there is no difference
        assertEquals(shown(24, 1, down = false), shown(24, 1, down = true))
    }

    @Test
    fun `every card has a place of its own and is read in its order, whichever way`() {
        for (count in 1..128) for (columns in 1..3) {
            val across = shown(count, columns, down = false)
            assertEquals((1..count).toList(), across.flatten().filter { it > 0 })
            val down = shown(count, columns, down = true)
            assertEquals((1..count).toList(), (0 until columns).flatMap { c -> down.map { it[c] } }.filter { it > 0 })
        }
    }
}
