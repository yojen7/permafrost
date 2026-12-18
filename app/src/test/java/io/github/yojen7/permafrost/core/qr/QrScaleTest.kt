package io.github.yojen7.permafrost.core.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The scaling of a QR grid onto pixels is decided in one place, [QRCodeGenerator.Scale] and
 * [QRCodeGenerator.fillRow], which the address and export bitmaps and the signed animation's
 * view all use (Q-D1, R-008).
 */
class QrScaleTest {

    private val modules = Array(5) { y -> BooleanArray(5) { x -> (x + y) % 2 == 0 } }

    @Test
    fun scaleIsTheLargestWholeMultipleCentred() {
        val s = QRCodeGenerator.Scale(n = 33, size = 768)
        assertEquals(768 / 35, s.multiple)
        assertEquals((768 - 33 * s.multiple) / 2, s.padding)
        assertEquals(33 * s.multiple, s.span)
    }

    @Test
    fun aSizeTooSmallForTheCodeIsRaisedToWhatItNeeds() {
        val s = QRCodeGenerator.Scale(n = 33, size = 10)
        assertEquals(1, s.multiple)
        assertEquals(1, s.padding)
        assertEquals(33, s.span)
    }

    @Test
    fun fillRowDrawsTheModulesScaledAndCentred() {
        val size = 21
        val scale = QRCodeGenerator.Scale(5, size) // 21 / 7 = 3 pixels a module, padding 3
        assertEquals(3, scale.multiple)
        assertEquals(3, scale.padding)
        val out = BooleanArray(size)
        // The margin rows are blank
        for (y in listOf(0, 2, 18, 20)) {
            out.fill(true)
            QRCodeGenerator.fillRow(modules, scale, size, y, out)
            assertFalse("row $y", out.any { it })
        }
        // The first module row: modules 0, 2, 4 dark, three pixels each, from pixel 3
        QRCodeGenerator.fillRow(modules, scale, size, 3, out)
        for (x in 0 until size) {
            val mx = x - 3
            val expected = mx in 0 until 15 && modules[0][mx / 3]
            assertEquals("x $x", expected, out[x])
        }
        assertTrue(out[3] && !out[6] && out[9])
    }
}
