package com.gorunjinian.metrovault.feature.settings

import com.gorunjinian.metrovault.core.storage.ChangeResult
import com.gorunjinian.metrovault.core.storage.Vault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * U10b-1: the Security screen must not show which vault is open. Its rows come from a function that
 * takes nothing, so they are the same in every session, and nothing on it names a decoy or a duress
 * password.
 */
class SecurityRowsTest {

    @Test
    fun `the rows are the same two in every session`() {
        assertEquals(listOf(SecurityRow.CHANGE_PASSWORD, SecurityRow.KEEP_SCREEN_ON), securityRows())
        // It takes no session, no wallet, nothing
        val method = Class.forName("com.gorunjinian.metrovault.feature.settings.SecuritySettingsScreenKt")
            .methods.single { it.name == "securityRows" }
        assertEquals(0, method.parameterCount)
    }

    @Test
    fun `nothing on the screen names a decoy or a duress password`() {
        val texts = listOf(SECURITY_INFO) + ChangeResultValues.mapNotNull(::changePasswordMessage)
        for (text in texts) for (word in listOf("decoy", "duress", "main", "wipe")) {
            assertFalse("\"$text\" says $word", text.lowercase().contains(word))
        }
    }

    @Test
    fun `a refused new password says only that it is unavailable`() {
        assertEquals(Vault.PASSWORD_UNAVAILABLE, changePasswordMessage(ChangeResult.Unavailable))
        assertNull(changePasswordMessage(ChangeResult.Changed))
    }

    private val ChangeResultValues = listOf(
        ChangeResult.Changed, ChangeResult.WrongPassword, ChangeResult.Unavailable,
        ChangeResult.Cancelled, ChangeResult.LockedOut, ChangeResult.Failed
    )
}
