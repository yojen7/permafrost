package io.github.yojen7.permafrost.core.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Paths

/** Setup tells the person how many times the screen lock is asked for, duress password included (V-D10). */
class SetupLockNoteTest {

    private fun read(path: String) = String(Files.readAllBytes(Paths.get(path)), Charsets.UTF_8)

    @Test
    fun theDuressNoteCountsTheExtraPromptAndTheScreenSwitchesToIt() {
        val strings = read("src/main/res/values/strings_step1.xml")
        assertTrue(Regex("""name="setup_lock_note_duress">[^<]*once more[^<]*duress""").containsMatchIn(strings))
        assertTrue(read("src/main/res/layout/screen_setup.xml").contains("@+id/setup_lock_note"))
        val screen = read("src/main/java/io/github/yojen7/permafrost/feature/auth/SetupPasswordScreen.kt")
        assertTrue(screen.contains("if (state.useDuress) R.string.setup_lock_note_duress else R.string.setup_lock_note"))
    }
}
