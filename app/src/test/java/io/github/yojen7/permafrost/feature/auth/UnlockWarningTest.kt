package io.github.yojen7.permafrost.feature.auth

import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.ResStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UnlockWarningTest {
    @Test
    fun `source contract shows a fixed threshold and no remaining count`() {
        assertEquals(
            "10 wrong passwords erase everything Permafrost stores. The count starts again when you unlock with your main password.",
            ResStrings["unlock_warning"].replace("%1\$d", Vault.MAX_FAILURES.toString()),
        )
        val source = File("src/main/java/io/github/yojen7/permafrost/feature/auth/UnlockScreen.kt")
        assertTrue(source.readText().contains("context.getString(R.string.unlock_warning, Vault.MAX_FAILURES)"))
    }
}
