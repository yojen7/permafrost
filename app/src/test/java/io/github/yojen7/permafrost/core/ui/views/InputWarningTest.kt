package io.github.yojen7.permafrost.core.ui.views

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rule behind the keyboard warning. */
class InputWarningTest {

    @Test
    fun aSystemKeyboardAndNoServicesGiveNoWarning() {
        assertFalse(inputNeedsWarning(true, emptyList()))
        assertFalse(inputNeedsWarning(true, listOf(true, true)))
    }

    @Test
    fun aKeyboardThatIsNotASystemAppWarns() {
        assertTrue(inputNeedsWarning(false, emptyList()))
    }

    @Test
    fun anAccessibilityServiceThatIsNotASystemAppWarns() {
        assertTrue(inputNeedsWarning(true, listOf(true, false)))
    }

    @Test
    fun settingsThatCannotBeReadWarn() {
        assertTrue(inputNeedsWarning(null, emptyList()))
    }
}
