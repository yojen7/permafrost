package io.github.yojen7.permafrost.core.ui.dialogs

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.WalletPassphrases
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * What a screen is told as a passphrase is asked for ([PassphrasePromptState.onChange]): it shows
 * a dialog for each prompt it is given, and takes the dialog down for null.
 */
class PassphrasePromptChangesTest {

    @get:Rule
    val crashes = CrashRule()

    /** Refuses every passphrase but "right". */
    private val wallet = object : WalletPassphrases {
        override fun needsPassphraseInput(walletId: String) = walletId == "a"
        override fun canReadKey(walletId: String) = true
        override suspend fun setSessionPassphrase(walletId: String, passphrase: CharArray) =
            String(passphrase).let { if (it == "right") null else "refused: $it" }
        override fun passphraseFingerprint(walletId: String, passphrase: CharArray) = "fp"
    }
    private val loop = TestLoop(immediate = true)
    private val state = PassphrasePromptState(wallet, Scope(loop))

    /** Each change: the prompt's refusal ("asked" on the first ask), or "closed". */
    private val changes = mutableListOf<String>()
    private var opened = 0

    init {
        state.onChange = { prompt -> changes += if (prompt == null) "closed" else prompt.error ?: "asked" }
    }

    private fun metadata(id: String) = WalletMetadata(
        id = id,
        name = "Wallet $id",
        derivationPath = "m/84'/0'/0'",
        masterFingerprint = "fp-$id",
        hasPassphrase = id == "a",
        createdAt = 0L
    )

    @Test
    fun aWalletWithoutAPassphraseShowsNoDialog() {
        state.open(metadata("plain")) { opened++ }

        assertEquals(emptyList<String>(), changes)
        assertEquals(1, opened)
    }

    @Test
    fun aRefusedPassphraseClosesTheDialogAndAsksAgainSayingWhy() {
        state.open(metadata("a")) { opened++ }
        state.confirm("wrong".toCharArray())

        assertEquals(listOf("asked", "closed", "refused: wrong"), changes)
        assertEquals(0, opened)

        state.confirm("right".toCharArray())

        assertEquals(listOf("asked", "closed", "refused: wrong", "closed"), changes)
        assertEquals(1, opened)
    }

    @Test
    fun backingOutClosesTheDialog() {
        state.open(metadata("a")) { opened++ }
        state.cancel()

        assertEquals(listOf("asked", "closed"), changes)
        assertEquals(0, opened)
    }
}
