package io.github.yojen7.permafrost.core.ui.views

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** F-140: the rule behind the keyboard warning, and that nothing is kept for it. */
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

    @Test
    fun theCheckWritesNoFile() {
        val source = File("src/main/java/io/github/yojen7/permafrost/core/ui/views/InputWarning.kt").readText()
        for (writer in listOf("java.io", "File(", "SharedPreferences", "openFileOutput", "writeText"))
            assertFalse("the check uses $writer", source.contains(writer))
    }
}
