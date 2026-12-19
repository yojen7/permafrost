package io.github.yojen7.permafrost.feature.auth

import io.github.yojen7.permafrost.core.storage.Vault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Setup's checks on what was typed: length, confirmation, and the passwords all different. */
class SetupPasswordErrorTest {
    private val ok = "test-main-pass-1"

    @Test
    fun `the main password alone is enough`() {
        assertNull(setupPasswordError(ok, ok, null, null))
    }

    @Test
    fun `each password needs eight characters and its confirmation`() {
        assertEquals("Use at least 8 characters for the password.", setupPasswordError("short", "short", null, null))
        assertEquals("The two passwords don't match.", setupPasswordError(ok, "test-main-pass-2", null, null))
        assertEquals("Use at least 8 characters for the decoy password.", setupPasswordError(ok, ok, "short" to "short", null))
        assertEquals("The two decoy passwords don't match.", setupPasswordError(ok, ok, "test-decoy-pass-1" to "x", null))
        assertEquals("Use at least 8 characters for the duress password.", setupPasswordError(ok, ok, null, "short" to "short"))
        assertEquals("The two duress passwords don't match.", setupPasswordError(ok, ok, null, "test-duress-pass-1" to "x"))
    }

    @Test
    fun `the passwords must all be different`() {
        val d = "test-decoy-pass-1"
        assertEquals("Use a different password for each of main, decoy and duress.", setupPasswordError(ok, ok, ok to ok, null))
        assertEquals("Use a different password for each of main, decoy and duress.", setupPasswordError(ok, ok, null, ok to ok))
        assertEquals("Use a different password for each of main, decoy and duress.", setupPasswordError(ok, ok, d to d, d to d))
        assertNull(setupPasswordError(ok, ok, d to d, "test-duress-pass-1" to "test-duress-pass-1"))
    }

    @Test
    fun `unpaired UTF-16 surrogates are refused with a clear sentence and valid pairs are accepted`() {
        val bad = "bad-\uD83D-pass"
        assertEquals(Vault.PASSWORD_UNENCODABLE, setupPasswordError(bad, bad, null, null))
        assertEquals(Vault.PASSWORD_UNENCODABLE, setupPasswordError(ok, bad, null, null))
        assertEquals(Vault.PASSWORD_UNENCODABLE, setupPasswordError(ok, ok, bad to bad, null))
        assertEquals(Vault.PASSWORD_UNENCODABLE, setupPasswordError(ok, ok, null, bad to bad))
        val emoji = "valid-\uD83D\uDD11-pass"
        assertNull(setupPasswordError(emoji, emoji, null, null))
    }
}
