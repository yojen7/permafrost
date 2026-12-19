package io.github.yojen7.permafrost.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The vault and unlock texts live in strings XML and layouts, not in code.
 * What a screen shows is the platform's to check; this holds the words, and that the code no
 * longer carries them.
 */
class VaultStateStringsTest {

    @Test
    fun theMovedTextsAreUnchanged() {
        val expected = mapOf(
            "password_reuse_warning" to "Keep your main, decoy and duress passwords different. Reusing one can hide a wallet or erase it on unlock.",
            "input_environment_warning" to "A keyboard or accessibility service that isn't part of the system is on, and it may read what you type. Switch to the system keyboard and turn the service off before you type a password or passphrase.",
            "unlock_warning" to "%1\$d wrong passwords erase everything Permafrost stores. The count starts again when you unlock with your main password.",
            "confirm_delete_wallet" to "Delete wallet for good",
            "delete_wallet" to "Delete wallet",
            "unsupported_no_strongbox" to "Permafrost keeps seeds only under a key in a StrongBox secure element, and this device does not report one. There is no software fallback.",
            "unsupported_no_screen_lock" to "Set a screen lock (PIN, pattern or password) in the system settings, then open Permafrost again.",
            "unsupported_key_refused" to "This phone's secure chip refused to make Permafrost's key, so nothing can be stored safely. Restart the phone and open Permafrost again.",
            "unsupported_damaged_vault" to "The stored data is damaged or in a format this version doesn't read. To restore from your paper seed, start over.",
            "unsupported_cleanup_failed" to "Permafrost couldn't finish erasing its stored data. Tap Retry cleanup.",
            "cleanup_incomplete_title" to "Cleanup incomplete",
            "retry_cleanup" to "Retry cleanup",
            "cannot_read_vault_title" to "The stored wallet can't be read",
            "erase_vault_failed" to "Couldn't erase the stored wallet. Try again.",
            "start_over_title" to "Erase the stored wallet?",
            "start_over_text" to "Start over erases the stored wallet from this device for good. It can then be restored only from your paper seed.",
            "erase" to "Erase",
        )
        for ((name, text) in expected) assertEquals(name, text, ResStrings[name])
    }

    @Test
    fun theScreensCarryNoneOfThemInCode() {
        val base = "src/main/java/io/github/yojen7/permafrost/"
        val files = listOf("feature/auth/VaultStateScreens.kt", "feature/auth/UnlockScreen.kt", "feature/settings/ChangePasswordDialog.kt")
        for (f in files) {
            val src = File(base + f).readText()
            for (phrase in listOf("Cleanup incomplete", "Retry cleanup", "The stored wallet can't be read", "Couldn't erase", "Delete wallet for good",
                "Keep your main", "wrong passwords erase", "StrongBox secure element", "Erase the stored wallet")) {
                assertFalse("$f still says \"$phrase\"", src.contains(phrase))
            }
            assertFalse("$f builds a Button in code", Regex("""\bButton\(context\)""").containsMatchIn(src))
        }
        assertFalse(File(base + "feature/auth/AuthViewModel.kt").readText().contains("They may read your password"))
        val layout = File("src/main/res/layout/screen_unlock.xml").readText()
        for (id in listOf("unlock_input_warning", "unlock_warning", "unlock_delete", "unlock_delete_cancel")) {
            assertTrue(id, layout.contains("@+id/$id"))
        }
        assertTrue(File("src/main/res/layout/screen_message.xml").readText().contains("@+id/message_erase"))
    }
}
