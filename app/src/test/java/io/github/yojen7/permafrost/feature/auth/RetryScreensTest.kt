package io.github.yojen7.permafrost.feature.auth

import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.ui.ResStrings
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The two states whose screen tries again, a vault file that couldn't be looked up and a wipe cut
 * short: each has its own title, text and action, and only the second speaks of erasing. (The screen
 * itself is checked on the emulator.)
 */
class RetryScreensTest {

    /** The title, text and action of the screen for [reason], in English. */
    private fun page(reason: UnsupportedReason): List<String> {
        val (title, action) = checkNotNull(retryLabels(reason))
        return listOf(title, unsupportedReasonText(reason), action).map { id ->
            ResStrings[R.string::class.java.fields.single { it.getInt(null) == id }.name]
        }
    }

    @Test
    fun `a vault file that couldn't be looked up and a wipe cut short each have their own screen`() {
        assertEquals(
            listOf(
                "Couldn't check the stored wallet",
                "Permafrost couldn't check its stored wallet. Nothing was erased. Tap Retry to check again.",
                "Retry",
            ),
            page(UnsupportedReason.VAULT_UNCHECKED),
        )
        assertEquals(
            listOf(
                "Cleanup incomplete",
                "Permafrost couldn't finish erasing its stored data. Tap Retry cleanup.",
                "Retry cleanup",
            ),
            page(UnsupportedReason.CLEANUP_FAILED),
        )
    }
}
