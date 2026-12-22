package io.github.yojen7.permafrost.feature.auth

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
        assertEquals("Use at least 8 characters for the app password.", setupPasswordError("short", "short", null, null))
        assertEquals("The two app passwords don't match.", setupPasswordError(ok, "test-main-pass-2", null, null))
        assertEquals("Use at least 8 characters for the decoy password.", setupPasswordError(ok, ok, "short" to "short", null))
        assertEquals("The two decoy passwords don't match.", setupPasswordError(ok, ok, "test-decoy-pass-1" to "x", null))
        assertEquals("Use at least 8 characters for the duress password.", setupPasswordError(ok, ok, null, "short" to "short"))
        assertEquals("The two duress passwords don't match.", setupPasswordError(ok, ok, null, "test-duress-pass-1" to "x"))
    }

    @Test
    fun `the passwords must all be different`() {
        val d = "test-decoy-pass-1"
        assertEquals("Keep your passwords different.", setupPasswordError(ok, ok, ok to ok, null))
        assertEquals("Keep your passwords different.", setupPasswordError(ok, ok, null, ok to ok))
        assertEquals("Keep your passwords different.", setupPasswordError(ok, ok, d to d, d to d))
        assertNull(setupPasswordError(ok, ok, d to d, "test-duress-pass-1" to "test-duress-pass-1"))
    }

    @Test
    fun `only printable ASCII is allowed in every password and confirmation`() {
        val printable = (' '..'~').joinToString("")
        assertNull(setupPasswordError(printable, printable, null, null))
        val rule = "Use only printable ASCII for the password (letters A to Z and a to z, digits, punctuation and spaces)."
        for (bad in listOf("$ok\u001f", "$ok\u007f", "$ok\u00e9", "$ok\uD83D", "\uD83D\uDD11".repeat(4))) {
            assertEquals(rule, setupPasswordError(bad, bad, null, null))
            assertEquals(rule, setupPasswordError(ok, bad, null, null))
            assertEquals(rule, setupPasswordError(ok, ok, bad to bad, null))
            assertEquals(rule, setupPasswordError(ok, ok, null, bad to bad))
        }
    }
}
