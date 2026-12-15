package io.github.yojen7.permafrost.feature.transaction

import android.view.MotionEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which touches the Sign button drops: any that arrived with another app's window over this one. */
class ObscuredTouchTest {

    @Test
    fun `a touch under a window that covers part of this one is dropped`() {
        assertTrue(isObscuredTouch(MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED))
        assertTrue(isObscuredTouch(MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED or MotionEvent.FLAG_CANCELED))
    }

    @Test
    fun `a touch through a window that covers the button is dropped`() {
        assertTrue(isObscuredTouch(MotionEvent.FLAG_WINDOW_IS_OBSCURED))
        assertTrue(isObscuredTouch(MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED))
    }

    @Test
    fun `any other touch presses the button`() {
        assertFalse(isObscuredTouch(0))
        assertFalse(isObscuredTouch(MotionEvent.FLAG_CANCELED))
        // The two flags are the platform's: 0x1 and 0x2
        assertTrue(MotionEvent.FLAG_WINDOW_IS_OBSCURED == 0x1 && MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED == 0x2)
    }
}
