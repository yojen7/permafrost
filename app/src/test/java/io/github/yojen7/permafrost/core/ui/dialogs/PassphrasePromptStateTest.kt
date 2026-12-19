package io.github.yojen7.permafrost.core.ui.dialogs

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Dispatcher
import io.github.yojen7.permafrost.core.run.OneShot
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.WalletPassphrases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Which passphrases are asked for before a wallet opens, in what order, and when it doesn't open. */
class PassphrasePromptStateTest {

    @get:Rule
    val crashes = CrashRule()

    /** Records what was entered, in order. */
    private class FakeWallet : WalletPassphrases {
        val needing = mutableSetOf<String>()
        /** The wallets whose key reads, with what the fake fingerprint starts with. */
        val mnemonics = mutableMapOf<String, List<String>>()
        val entered = mutableListOf<Pair<String, String>>()

        /** Every passphrase array setSessionPassphrase was given, the arrays themselves. */
        val given = mutableListOf<CharArray>()

        /** Each passphrase as setSessionPassphrase read it: it must not have been zeroed before. */
        val readAs = mutableListOf<String>()

        /** While set, applying a passphrase waits for it, like the key derivation does. */
        var enterGate: OneShot<Unit>? = null

        /** Passphrases that give another fingerprint than the wallet's, refused when entered. */
        val wrong = mutableSetOf<String>()

        override fun needsPassphraseInput(walletId: String) = walletId in needing

        override fun canReadKey(walletId: String) = walletId in mnemonics

        override suspend fun setSessionPassphrase(walletId: String, passphrase: CharArray): String? {
            given += passphrase
            enterGate?.await()
            val typed = String(passphrase)
            readAs += typed
            if (typed in wrong) return "mismatch: $typed"
            entered += walletId to typed
            return null
        }

        override fun passphraseFingerprint(walletId: String, passphrase: CharArray) =
            "${mnemonics.getValue(walletId).first()}+${String(passphrase)}"
    }

    /** Runs the newest work first, the order in which a dropped request cleans up last. */
    private class NewestFirst : Dispatcher() {
        private val pending = ArrayDeque<Runnable>()

        override fun dispatch(task: Runnable) = pending.addLast(task)

        override fun schedule(delayMs: Long, task: Runnable): io.github.yojen7.permafrost.core.run.Removable =
            error("unused")

        fun runAll() {
            while (pending.isNotEmpty()) pending.removeLast().run()
        }
    }

    private val loop = TestLoop(immediate = true)
    private val wallet = FakeWallet()
    private val state = PassphrasePromptState(wallet, Scope(loop))

    /** The wallets that became ready to open, in order. */
    private val ready = mutableListOf<String>()

    /** What the screen is told ([PassphrasePromptState.onChange]): the refusal, "asked", or "closed". */
    private val changes = mutableListOf<String>()

    init {
        state.onChange = { prompt -> changes += if (prompt == null) "closed" else prompt.error ?: "asked" }
    }

    private fun metadata(id: String, hasPassphrase: Boolean = false) = WalletMetadata(
        id = id,
        name = "Wallet $id",
        derivationPath = "m/84'/0'/0'",
        masterFingerprint = "fp-$id",
        hasPassphrase = hasPassphrase,
        createdAt = 0L
    )

    private fun PassphrasePromptState.confirm(passphrase: String) = confirm(passphrase.toCharArray())

    private fun CharArray.zeroed() = all { it == '\u0000' }

    private fun open(metadata: WalletMetadata) =
        state.open(metadata) { ready += metadata.id }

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
        assertEquals("no dialog", emptyList<String>(), changes)
    }

    // ==================== Single-seed wallets ====================

    @Test
    fun aPassphraseWalletOpensAfterItsPassphraseIsEntered() {
        open(passphraseWallet("a"))

        val prompt = state.current!!
        assertEquals("Wallet a", prompt.label)
        assertNull("nothing was refused yet", prompt.error)
        assertEquals("seed-a+secret", state.fingerprint(prompt, "secret".toCharArray()))
        assertTrue(ready.isEmpty())

        state.confirm("secret")

        assertEquals(listOf("a" to "secret"), wallet.entered)
        assertEquals(listOf("a"), ready)
        assertNull(state.current)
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
        assertEquals(listOf("asked", "closed"), changes)
    }

    @Test
    fun theWalletOpensOnlyOnceItsPassphraseIsInPlace() {
        val gate = OneShot<Unit>().also { wallet.enterGate = it }
        open(passphraseWallet("a"))

        state.confirm("secret")
        assertNull("the dialog closes at once", state.current)
        assertTrue("opening now would use the wrong seed", ready.isEmpty())

        gate.complete(Unit)
        assertEquals(listOf("a"), ready)
    }

    @Test
    fun aSecondTapOnConfirmChangesNothing() {
        val gate = OneShot<Unit>().also { wallet.enterGate = it }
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
    }

    // ==================== A passphrase that opens another wallet ====================

    @Test
    fun aPassphraseThatGivesAnotherFingerprintIsRefusedAndAskedAgain() {
        wallet.wrong += "secrte"
        open(passphraseWallet("a"))

        state.confirm("secrte")

        // Nothing opens; the same wallet is asked about again, saying why
        assertTrue(ready.isEmpty())
        assertTrue(wallet.entered.isEmpty())
        val again = state.current!!
        assertEquals("Wallet a", again.label)
        assertEquals("mismatch: secrte", again.error)
        assertEquals("the dialog closes and asks again, saying why", listOf("asked", "closed", "mismatch: secrte"), changes)

        state.confirm("secret")

        assertEquals(listOf("a" to "secret"), wallet.entered)
        assertEquals(listOf("a"), ready)
        assertNull(state.current)
        assertEquals(listOf("asked", "closed", "mismatch: secrte", "closed"), changes)
    }

    @Test
    fun backingOutAfterARefusedPassphraseOpensNothing() {
        wallet.wrong += "secrte"
        open(passphraseWallet("a"))
        state.confirm("secrte")

        state.cancel()

        assertNull(state.current)
        assertTrue(ready.isEmpty())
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
    }

    @Test
    fun aDroppedRequestDoesNotCloseThePromptThatReplacedIt() {
        val dispatcher = NewestFirst()
        val state = PassphrasePromptState(wallet, Scope(dispatcher))
        state.open(passphraseWallet("a")) { ready += "a" }
        dispatcher.runAll()
        assertEquals("Wallet a", state.current!!.label)

        state.open(passphraseWallet("b")) { ready += "b" }
        dispatcher.runAll()

        assertEquals("Wallet b", state.current?.label)
    }

    @Test
    fun aRequestDroppedWhileApplyingAPassphraseNeverOpens() {
        val gate = OneShot<Unit>().also { wallet.enterGate = it }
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

    // ==================== The passphrase arrays ====================

    @Test
    fun theAnswerIsZeroedOnceAppliedAcceptedOrRefused() {
        wallet.wrong += "secrte"
        open(passphraseWallet("a"))
        val typo = "secrte".toCharArray()
        state.confirm(typo)
        val right = "secret".toCharArray()
        state.confirm(right)

        assertEquals("read intact by the wallet", listOf("secrte", "secret"), wallet.readAs)
        assertEquals(listOf(typo, right), wallet.given.toList().let { listOf(it[0], it[1]) })
        assertTrue(typo.zeroed())
        assertTrue(right.zeroed())
    }

    @Test
    fun anAnswerNothingTakesIsZeroedAtOnce() {
        val nobody = "secret".toCharArray()
        state.confirm(nobody)
        assertTrue("no prompt", nobody.zeroed())

        val gate = OneShot<Unit>().also { wallet.enterGate = it }
        open(passphraseWallet("a"))
        state.confirm("secret")
        val second = "again".toCharArray()
        state.confirm(second)
        assertTrue("a second tap", second.zeroed())
        gate.complete(Unit)
    }

    @Test
    fun anAnswerToADroppedRequestIsZeroed() {
        val dispatcher = NewestFirst()
        val state = PassphrasePromptState(wallet, Scope(dispatcher))
        state.open(passphraseWallet("a")) { ready += "a" }
        dispatcher.runAll()
        val answer = "secret".toCharArray()
        state.confirm(answer)
        // Replaced before the answer is taken
        state.open(metadata("plain")) { ready += "plain" }
        dispatcher.runAll()

        assertTrue(wallet.given.isEmpty())
        assertTrue(answer.zeroed())
        assertEquals(listOf("plain"), ready)
    }

    @Test
    fun onReadyRunsOnTheMainLoopThreadAfterBackgroundPassphraseCheck() {
        val mainThread = Thread.currentThread()
        val bgWallet = object : WalletPassphrases {
            override fun needsPassphraseInput(walletId: String) = true
            override fun canReadKey(walletId: String) = true
            override suspend fun setSessionPassphrase(walletId: String, passphrase: CharArray): String? =
                withContext(Dispatch.background) { null }
            override fun passphraseFingerprint(walletId: String, passphrase: CharArray) = "fp"
        }
        val promptState = PassphrasePromptState(bgWallet, Scope(loop))
        var readyThread: Thread? = null
        promptState.open(metadata("a", hasPassphrase = true)) { readyThread = Thread.currentThread() }
        promptState.confirm("secret".toCharArray())
        loop.runUntil { readyThread != null }
        assertSame(mainThread, readyThread)
    }
}
