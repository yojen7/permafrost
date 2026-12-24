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
    fun `each password needs eight characters and its confirmation, and is said under its own field`() {
        fun assertError(message: String, field: Int, actual: SetupError?) = assertEquals(SetupError(message, field), actual)
        assertError("Use at least 8 characters for the app password.", 0, setupPasswordError("short", "short", null, null))
        assertError("The two app passwords don't match.", 1, setupPasswordError(ok, "test-main-pass-2", null, null))
        assertError("Use at least 8 characters for the decoy password.", 2, setupPasswordError(ok, ok, "short" to "short", null))
        assertError("The two decoy passwords don't match.", 3, setupPasswordError(ok, ok, "test-decoy-pass-1" to "x", null))
        assertError("Use at least 8 characters for the duress password.", 4, setupPasswordError(ok, ok, null, "short" to "short"))
        assertError("The two duress passwords don't match.", 5, setupPasswordError(ok, ok, null, "test-duress-pass-1" to "x"))
    }

    @Test
    fun `the passwords must all be different, and the later of two is the one to change`() {
        val d = "test-decoy-pass-1"
        fun different(field: Int) = SetupError("Keep your passwords different.", field)
        assertEquals(different(2), setupPasswordError(ok, ok, ok to ok, null))
        assertEquals(different(4), setupPasswordError(ok, ok, null, ok to ok))
        assertEquals(different(4), setupPasswordError(ok, ok, d to d, d to d))
        assertNull(setupPasswordError(ok, ok, d to d, "test-duress-pass-1" to "test-duress-pass-1"))
    }

    @Test
    fun `only printable ASCII is allowed in every password and confirmation`() {
        val printable = (' '..'~').joinToString("")
        assertNull(setupPasswordError(printable, printable, null, null))
        fun rule(field: Int) =
            SetupError("Use only printable ASCII for the password (letters A to Z and a to z, digits, punctuation and spaces).", field)
        for (bad in listOf("$ok\u001f", "$ok\u007f", "$ok\u00e9", "$ok\uD83D", "\uD83D\uDD11".repeat(4))) {
            assertEquals(rule(0), setupPasswordError(bad, bad, null, null))
            assertEquals(rule(1), setupPasswordError(ok, bad, null, null))
            assertEquals(rule(2), setupPasswordError(ok, ok, bad to bad, null))
            assertEquals(rule(4), setupPasswordError(ok, ok, null, bad to bad))
        }
    }
}
