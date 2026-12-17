package io.github.yojen7.permafrost.feature.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UnlockWarningTest {
    @Test
    fun `source contract shows a fixed threshold and no remaining count`() {
        assertEquals("10 incorrect unlock attempts erase the vault.", UNLOCK_WARNING)
        val source = File("src/main/java/io/github/yojen7/permafrost/feature/auth/UnlockScreen.kt")
        assertTrue(source.readText().contains("text = UNLOCK_WARNING"))
    }
}
