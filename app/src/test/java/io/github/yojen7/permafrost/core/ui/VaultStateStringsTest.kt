package io.github.yojen7.permafrost.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The texts V wrote in code (Q-D6) now live in strings XML and layouts, and read as they did.
 * What a screen shows is the platform's to check; this holds the words, and that the code no
 * longer carries them.
 */
class VaultStateStringsTest {

    @Test
    fun theMovedTextsAreUnchanged() {
        val expected = mapOf(
            "password_reuse_warning" to "Keep your main, decoy and duress passwords different. Reusing one can hide a wallet or erase it on unlock.",
            "input_environment_warning" to "A keyboard or accessibility service that is not part of the system is active. It may read what you type. Check the system settings before you enter your password.",
            "unlock_warning" to "%1\$d incorrect unlock attempts erase the vault.",
            "confirm_delete_wallet" to "Confirm delete wallet",
            "delete_wallet" to "Delete wallet",
            "unsupported_no_strongbox" to "Permafrost keeps seeds only under a key in a StrongBox secure element, and this device does not report one. There is no software fallback.",
            "unsupported_no_screen_lock" to "Set a screen lock (PIN or password) in the system settings, then open Permafrost again.",
            "unsupported_key_refused" to "The secure element refused the key.",
            "unsupported_damaged_vault" to "The stored vault is damaged or has an unsupported format. To restore from your paper seed, start over.",
            "unsupported_cleanup_failed" to "The app could not finish clearing stored data. Retry cleanup before continuing.",
            "cleanup_incomplete_title" to "Cleanup incomplete",
            "retry_cleanup" to "Retry cleanup",
            "cannot_read_vault_title" to "Cannot read vault",
            "erase_vault_failed" to "Could not erase the vault. Try again.",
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
            for (phrase in listOf("Cleanup incomplete", "Retry cleanup", "Cannot read vault", "Could not erase", "Confirm delete wallet",
                "Keep your main", "incorrect unlock attempts", "StrongBox secure element", "Erase the stored wallet")) {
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
