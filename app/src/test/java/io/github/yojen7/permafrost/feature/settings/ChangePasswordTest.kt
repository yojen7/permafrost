package io.github.yojen7.permafrost.feature.settings

import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.domain.Wallet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Change password: what it refuses before the vault is asked, what the vault's answers say, and
 * which fields each message is about (it goes when one of them changes).
 *
 * U10b-1: Settings must not show which vault is open. Its screen takes no wallet and no session,
 * so its rows are the same in every session. The general warning is independent of every result.
 */
class ChangePasswordTest {

    private val results = listOf(
        ChangeResult.Changed, ChangeResult.WrongPassword, ChangeResult.Unavailable,
        ChangeResult.Cancelled, ChangeResult.LockedOut, ChangeResult.Failed
    )

    private fun chars(text: String) = text.toCharArray()

    @Test
    fun `a new password under 8 characters is refused, and that is about the new password`() {
        for (short in listOf("", "short", "1234567")) {
            val error = newPasswordError(chars(short), chars(short))!!
            assertEquals("New password must be at least 8 characters", error.message)
            assertEquals(setOf(PasswordField.NEW), error.about)
        }
        assertNull(newPasswordError(chars("12345678"), chars("12345678")))
    }

    @Test
    fun `new passwords that differ are refused, and that is about both of them`() {
        for ((new, again) in listOf("test-pass-2" to "test-pass-3", "test-pass-2" to "", "test-pass-2" to "test-pass-22", "test-pass-2" to "Test-pass-2")) {
            val error = newPasswordError(chars(new), chars(again))!!
            assertEquals("The two new passwords don't match.", error.message)
            assertEquals(setOf(PasswordField.NEW, PasswordField.AGAIN), error.about)
        }
        // Too short is said first, as before the port
        assertEquals(setOf(PasswordField.NEW), newPasswordError(chars("short"), chars("other"))!!.about)
    }

    @Test
    fun `an error goes when a field it is about changes, and not before`() {
        // The stale error of the "before" set: "do not match" stayed after the fields were fixed
        val mismatch = newPasswordError(chars("test-pass-2"), chars("test-pass-3"))!!
        assertFalse(PasswordField.CURRENT in mismatch.about)
        assertTrue(PasswordField.NEW in mismatch.about)
        assertTrue(PasswordField.AGAIN in mismatch.about)

        assertEquals(setOf(PasswordField.CURRENT), changePasswordError(ChangeResult.WrongPassword)!!.about)
        assertEquals(setOf(PasswordField.NEW, PasswordField.AGAIN), changePasswordError(ChangeResult.Unavailable)!!.about)
        // About no field in particular: any change starts another try
        for (result in listOf(ChangeResult.Cancelled, ChangeResult.LockedOut, ChangeResult.Failed)) {
            assertEquals("$result", PasswordField.entries.toSet(), changePasswordError(result)!!.about)
        }
    }

    @Test
    fun `every answer of the vault but success is an error with the wording from before the port`() {
        assertNull(changePasswordError(ChangeResult.Changed))
        assertNull(changePasswordMessage(ChangeResult.Changed))
        val said = results.filter { it != ChangeResult.Changed }.associateWith { changePasswordError(it)!!.message }
        assertEquals(
            mapOf(
                ChangeResult.WrongPassword to "Wrong current password.",
                ChangeResult.Unavailable to "This password can't be used. Choose another.",
                ChangeResult.Cancelled to "The screen lock was cancelled, so the password wasn't changed.",
                ChangeResult.LockedOut to "Too many wrong screen lock attempts. Wait until the screen lock lets you try again.",
                ChangeResult.Failed to "The password wasn't changed, and nothing else was. Try again.",
            ),
            said
        )
    }

    @Test
    fun `a refused new password says only that it is unavailable`() {
        assertEquals(Vault.PASSWORD_UNAVAILABLE, changePasswordMessage(ChangeResult.Unavailable))
    }

    @Test
    fun `source contract wires the reuse warning and results do not reveal a vault role`() {
        val warning = io.github.yojen7.permafrost.core.ui.ResStrings["password_reuse_warning"]
        for (word in listOf("different", "hide", "erase")) {
            assertTrue(warning.contains(word))
        }
        val dialog = java.io.File("src/main/java/io/github/yojen7/permafrost/feature/settings/ChangePasswordDialog.kt")
        assertTrue(dialog.readText().contains("setMessage(context.getString(R.string.password_reuse_warning))"))
        val texts = results.mapNotNull(::changePasswordMessage) +
            warning + Vault.PASSWORD_CHARACTERS +
            newPasswordError(chars("short"), chars("short"))!!.message +
            newPasswordError(chars("test-pass-2"), chars("test-pass-3"))!!.message
        for (text in texts) for (word in listOf("decoy", "duress", "main", "wipe")) {
            assertFalse("\"$text\" says $word", text.lowercase().contains(word))
        }
    }

    @Test
    fun `every password must be printable ASCII, naming the offending fields`() {
        val ok = "test-pass-2"
        val bad = "bad-\uD83D-pass"

        val badOld = changePasswordInputError(chars(bad), chars(ok), chars(ok))!!
        assertEquals(Vault.PASSWORD_CHARACTERS, badOld.message)
        assertEquals(setOf(PasswordField.CURRENT), badOld.about)

        val badNew = changePasswordInputError(chars(ok), chars(bad), chars(ok))!!
        assertEquals(Vault.PASSWORD_CHARACTERS, badNew.message)
        assertEquals(setOf(PasswordField.NEW), badNew.about)

        val badAgain = changePasswordInputError(chars(ok), chars(ok), chars(bad))!!
        assertEquals(Vault.PASSWORD_CHARACTERS, badAgain.message)
        assertEquals(setOf(PasswordField.AGAIN), badAgain.about)

        val badBoth = changePasswordInputError(chars(ok), chars(bad), chars(bad))!!
        assertEquals(Vault.PASSWORD_CHARACTERS, badBoth.message)
        assertEquals(setOf(PasswordField.NEW, PasswordField.AGAIN), badBoth.about)

        val emoji = "valid-\uD83D\uDD11-pass"
        assertEquals(setOf(PasswordField.CURRENT), changePasswordInputError(chars(emoji), chars(ok), chars(ok))!!.about)
        assertEquals(Vault.PASSWORD_CHARACTERS, newPasswordError(chars(emoji), chars(emoji))!!.message)
        val printable = (' '..'~').joinToString("")
        assertNull(newPasswordError(chars(printable), chars(printable)))
    }

    @Test
    fun `the settings screen is given no wallet and no session`() {
        val constructor = SettingsScreen::class.java.constructors.single()
        for (type in constructor.parameterTypes) {
            assertFalse("$type", Wallet::class.java.isAssignableFrom(type))
            assertFalse("$type", VaultSession::class.java.isAssignableFrom(type))
        }
    }
}
