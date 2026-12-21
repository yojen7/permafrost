package io.github.yojen7.permafrost.feature.auth

import io.github.yojen7.permafrost.core.ui.ResStrings
import io.github.yojen7.permafrost.core.storage.Vault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Start over" on the lost-key screen erases the vault, so it asks first, in plain words: it
 * erases all wallet data, and only the paper seed, with its passphrase, brings the wallet back. The
 * lost-key screen is the same whatever vaults existed, and so is the question. (The dialog itself
 * is checked on the emulator.)
 */
class StartOverConfirmTest {

    private val text = (ResStrings["start_over_title"] + " " + ResStrings["start_over_text"]).lowercase()

    @Test
    fun `the question says it erases all wallet data, and that only the paper seed and any passphrase restore`() {
        assertTrue(text, "erase" in text)
        assertTrue(text, "all wallet data" in text)
        assertTrue(text, "for good" in text)
        assertTrue(text, "only from your paper seed, and its passphrase if you used one" in text)
    }

    @Test
    fun `the question names neither a decoy nor a duress password`() {
        assertFalse(text, "decoy" in text)
        assertFalse(text, "duress" in text)
    }

    @Test
    fun `unlock warns about the failure limit without a remaining count`() {
        assertEquals(
            "10 wrong passwords erase everything Permafrost stores. The count starts again when you unlock with your main password.",
            ResStrings["unlock_warning"].replace("%1\$d", Vault.MAX_FAILURES.toString()),
        )
    }
}
