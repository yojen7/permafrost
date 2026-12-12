package com.gorunjinian.metrovault.core.ui.dialogs

import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.domain.WalletPassphrases
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

/** Which passphrases are asked for before a wallet opens, in what order, and when it doesn't open. */
class PassphrasePromptStateTest {

    /** Records what was entered, in order. */
    private class FakeWallet : WalletPassphrases {
        val needing = mutableSetOf<String>()
        val mnemonics = mutableMapOf<String, List<String>>()
        val entered = mutableListOf<Pair<String, String>>()

        /** While set, applying a passphrase waits for it, like the key derivation does. */
        var enterGate: CompletableDeferred<Unit>? = null

        /** Passphrases that give another fingerprint than the wallet's, refused when entered. */
        val wrong = mutableSetOf<String>()

        override fun needsPassphraseInput(walletId: String) = walletId in needing

        override suspend fun getMnemonicForWallet(walletId: String) = mnemonics[walletId]

        override suspend fun setSessionPassphrase(walletId: String, passphrase: String): String? {
            enterGate?.await()
            if (passphrase in wrong) return "mismatch: $passphrase"
            entered += walletId to passphrase
            return null
        }

        override fun calculateFingerprint(mnemonic: List<String>, passphrase: String) =
            "${mnemonic.first()}+$passphrase"
    }

    /** Runs the newest work first, the order in which a dropped request cleans up last. */
    private class NewestFirst : CoroutineDispatcher() {
        private val pending = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) = pending.addLast(block)

        fun runAll() {
            while (pending.isNotEmpty()) pending.removeLast().run()
        }
    }

    private val wallet = FakeWallet()
    private val state = PassphrasePromptState(wallet, CoroutineScope(Dispatchers.Unconfined))

    /** The wallets that became ready to open, in order. */
    private val ready = mutableListOf<String>()

    /** The wallets that won't open, in order. */
    private val cancelled = mutableListOf<String>()

    private fun metadata(id: String, hasPassphrase: Boolean = false) = WalletMetadata(
        id = id,
        name = "Wallet $id",
        derivationPath = "m/84'/0'/0'",
        masterFingerprint = "fp-$id",
        hasPassphrase = hasPassphrase,
        createdAt = 0L
    )

    private fun open(metadata: WalletMetadata) =
        state.open(metadata, onCancel = { cancelled += metadata.id }) { ready += metadata.id }

    private fun passphraseWallet(id: String, hasPassphrase: Boolean = true): WalletMetadata {
        wallet.needing += id
        wallet.mnemonics[id] = listOf("seed-$id")
        return metadata(id, hasPassphrase)
    }

    // ==================== Nothing to ask ====================

    @Test
    fun aWalletThatNeedsNothingOpensWithoutAPrompt() {
        open(metadata("plain"))

        assertEquals(listOf("plain"), ready)
        assertNull(state.current)
        assertTrue(wallet.entered.isEmpty())
        assertTrue(cancelled.isEmpty())
    }

    // ==================== Single-seed wallets ====================

    @Test
    fun aPassphraseWalletOpensAfterItsPassphraseIsEntered() {
        open(passphraseWallet("a"))

        val prompt = state.current!!
        assertEquals("Wallet a", prompt.label)
        assertEquals("fp-a", prompt.fingerprint)
        assertNull("nothing was refused yet", prompt.error)
        assertEquals("seed-a+secret", state.fingerprint(prompt, "secret"))
        assertTrue(ready.isEmpty())

        state.confirm("secret")

        assertEquals(listOf("a" to "secret"), wallet.entered)
        assertEquals(listOf("a"), ready)
        assertNull(state.current)
        assertTrue(cancelled.isEmpty())
    }

    @Test
    fun anEmptyPassphraseIsAnAnswerToo() {
        open(passphraseWallet("a"))

        state.confirm("")

        assertEquals(listOf("a" to ""), wallet.entered)
        assertEquals(listOf("a"), ready)
    }

    @Test
    fun backingOutOpensNothing() {
        open(passphraseWallet("a"))

        state.cancel()

        assertNull(state.current)
        assertTrue(wallet.entered.isEmpty())
        assertTrue(ready.isEmpty())
        assertEquals(listOf("a"), cancelled)
    }

    @Test
    fun theWalletOpensOnlyOnceItsPassphraseIsInPlace() {
        val gate = CompletableDeferred<Unit>().also { wallet.enterGate = it }
        open(passphraseWallet("a"))

        state.confirm("secret")
        assertNull("the dialog closes at once", state.current)
        assertTrue("opening now would use the wrong seed", ready.isEmpty())

        gate.complete(Unit)
        assertEquals(listOf("a"), ready)
    }

    @Test
    fun aSecondTapOnConfirmChangesNothing() {
        val gate = CompletableDeferred<Unit>().also { wallet.enterGate = it }
        open(passphraseWallet("a"))

        state.confirm("secret")
        state.confirm("secret")
        gate.complete(Unit)

        assertEquals(listOf("a" to "secret"), wallet.entered)
        assertEquals(listOf("a"), ready)
    }

    @Test
    fun anUnreadableKeyAsksNothingAndOpensNothing() {
        val unreadable = passphraseWallet("a")
        wallet.mnemonics.clear()

        open(unreadable)

        assertNull(state.current)
        assertTrue(ready.isEmpty())
        assertEquals("the caller still hears it won't open", listOf("a"), cancelled)
    }

    // ==================== A passphrase that opens another wallet ====================

    @Test
    fun aPassphraseThatGivesAnotherFingerprintIsRefusedAndAskedAgain() {
        wallet.wrong += "secrte"
        open(passphraseWallet("a"))

        state.confirm("secrte")

        // Nothing opens; the same wallet is asked about again, saying why
        assertTrue(ready.isEmpty())
        assertTrue(cancelled.isEmpty())
        assertTrue(wallet.entered.isEmpty())
        val again = state.current!!
        assertEquals("Wallet a", again.label)
        assertEquals("mismatch: secrte", again.error)

        state.confirm("secret")

        assertEquals(listOf("a" to "secret"), wallet.entered)
        assertEquals(listOf("a"), ready)
        assertNull(state.current)
    }

    @Test
    fun backingOutAfterARefusedPassphraseOpensNothing() {
        wallet.wrong += "secrte"
        open(passphraseWallet("a"))
        state.confirm("secrte")

        state.cancel()

        assertNull(state.current)
        assertTrue(ready.isEmpty())
        assertEquals(listOf("a"), cancelled)
    }

    // ==================== One wallet at a time ====================

    @Test
    fun aNewRequestReplacesTheOneBeingAskedAbout() {
        open(passphraseWallet("a"))
        open(passphraseWallet("b"))

        assertEquals("Wallet b", state.current!!.label)
        state.confirm("secret")

        assertEquals(listOf("b" to "secret"), wallet.entered)
        assertEquals(listOf("b"), ready)
        assertNull("the dropped request must not come back", state.current)
        assertTrue("a replaced request wasn't cancelled by the user", cancelled.isEmpty())
    }

    @Test
    fun aDroppedRequestDoesNotCloseThePromptThatReplacedIt() {
        val dispatcher = NewestFirst()
        val state = PassphrasePromptState(wallet, CoroutineScope(dispatcher))
        state.open(passphraseWallet("a")) { ready += "a" }
        dispatcher.runAll()
        assertEquals("Wallet a", state.current!!.label)

        state.open(passphraseWallet("b")) { ready += "b" }
        dispatcher.runAll()

        assertEquals("Wallet b", state.current?.label)
    }

    @Test
    fun aRequestDroppedWhileApplyingAPassphraseNeverOpens() {
        val gate = CompletableDeferred<Unit>().also { wallet.enterGate = it }
        open(passphraseWallet("a"))
        state.confirm("secret")
        open(metadata("plain"))

        gate.complete(Unit)

        assertEquals(listOf("plain"), ready)
    }

    @Test
    fun theSameWalletCanBeAskedAboutAgainAfterBackingOut() {
        val wallet = passphraseWallet("a")
        open(wallet)
        state.cancel()

        open(wallet)
        state.confirm("secret")

        assertEquals(listOf("a"), ready)
    }
}
