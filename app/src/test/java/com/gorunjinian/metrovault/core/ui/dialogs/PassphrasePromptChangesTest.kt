package com.gorunjinian.metrovault.core.ui.dialogs

import com.gorunjinian.metrovault.core.run.Scope
import com.gorunjinian.metrovault.core.run.Unconfined
import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.domain.WalletPassphrases
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What a screen is told as a passphrase is asked for ([PassphrasePromptState.onChange]): it shows
 * a dialog for each prompt it is given, and takes the dialog down for null.
 */
class PassphrasePromptChangesTest {

    /** Refuses every passphrase but "right". */
    private val wallet = object : WalletPassphrases {
        override fun needsPassphraseInput(walletId: String) = walletId == "a"
        override suspend fun getMnemonicForWallet(walletId: String) = listOf("seed")
        override suspend fun setSessionPassphrase(walletId: String, passphrase: String) =
            if (passphrase == "right") null else "refused: $passphrase"
        override fun calculateFingerprint(mnemonic: List<String>, passphrase: String) = "fp"
    }
    private val state = PassphrasePromptState(wallet, Scope(Unconfined))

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
        state.confirm("wrong")

        assertEquals(listOf("asked", "closed", "refused: wrong"), changes)
        assertEquals(0, opened)

        state.confirm("right")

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
