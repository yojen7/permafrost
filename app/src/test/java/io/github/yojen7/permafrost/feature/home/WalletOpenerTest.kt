package io.github.yojen7.permafrost.feature.home

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Dispatcher
import io.github.yojen7.permafrost.core.run.OneShot
import io.github.yojen7.permafrost.core.run.Removable
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.WalletPassphrases
import io.github.yojen7.permafrost.domain.service.bitcoin.SeedTextRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/** What Home says of a passphrase, when its wallet opens and when not, and that no copy of a passphrase is left. */
class WalletOpenerTest {

    @get:Rule
    val crashes = CrashRule()

    /** Records what was entered, in order. */
    private class FakeWallet : WalletPassphrases {
        val needing = mutableSetOf<String>()
        val entered = mutableListOf<Pair<String, String>>()

        /** Every passphrase array setSessionPassphrase was given, the arrays themselves. */
        val given = mutableListOf<CharArray>()

        /** Each passphrase as setSessionPassphrase read it: it must not have been zeroed before. */
        val readAs = mutableListOf<String>()

        /** While set, applying a passphrase waits for it, like the key derivation does. */
        var enterGate: OneShot<Unit>? = null

        /** Passphrases that give another fingerprint than the wallet's, refused when entered. */
        val wrong = mutableSetOf<String>()

        /** False: the wallet's key can't be read, so nothing has a fingerprint and nothing is accepted. */
        var readable = true

        /** Each passphrase as the check read it, off the main thread, where it waits for [checkGate] while set. */
        val checked = CopyOnWriteArrayList<String>()
        var checkGate: CountDownLatch? = null

        /** Open once a check has begun: one that is dropped before that never reads the passphrase. */
        val checking = CountDownLatch(1)

        override fun needsPassphraseInput(walletId: String) = walletId in needing

        override fun canReadKey(walletId: String) = readable

        override suspend fun setSessionPassphrase(walletId: String, passphrase: CharArray): String? {
            given += passphrase
            enterGate?.await()
            val typed = String(passphrase)
            readAs += typed
            if (!readable) return "unreadable"
            if (typed in wrong) return "mismatch: $typed"
            entered += walletId to typed
            return null
        }

        override fun passphraseFingerprint(walletId: String, passphrase: CharArray): String? {
            checking.countDown()
            checkGate?.await()
            checked += String(passphrase)
            return if (!readable) null else if (String(passphrase) in wrong) "00000000" else "FP-$walletId"
        }
    }

    /** Home's field: what is typed, what it says, and every copy that was taken of it. */
    private class FakeField : WalletOpener.Field {
        var text = ""
        var asked = 0
        val copies = mutableListOf<CharArray>()

        /** What is said, each time that changes: "" for nothing, "matches", or what is wrong. */
        val said = mutableListOf("")

        override fun chars() = text.toCharArray().also { copies += it }

        override fun ask() {
            asked++
        }

        override fun say(problem: String?, matches: Boolean) {
            val now = problem ?: if (matches) "matches" else ""
            if (said.last() != now) said += now
        }
    }

    /** Runs the newest work first, the order in which dropped work cleans up last. */
    private class NewestFirst : Dispatcher() {
        private val pending = ArrayDeque<Runnable>()

        override fun dispatch(task: Runnable) = pending.addLast(task)

        override fun schedule(delayMs: Long, task: Runnable): Removable = error("unused")

        fun runAll() {
            while (pending.isNotEmpty()) pending.removeLast().run()
        }
    }

    private val loop = TestLoop(immediate = true)
    private val wallet = FakeWallet()
    private val field = FakeField()

    /** The wallets that became ready to open, in order. */
    private val ready = mutableListOf<String>()

    /** While set, loading the keys waits for it. */
    private var loadGate: OneShot<Unit>? = null

    /** Home on display: its scope, which ends as it is covered or leaves the stack. */
    private var home = Scope(loop)
    private var opener = opener(home)

    private fun opener(scope: Scope) = WalletOpener(wallet, scope, field) { ready += it.id; loadGate?.await() }

    private fun metadata(id: String, hasPassphrase: Boolean = false) = WalletMetadata(
        id = id,
        name = "Wallet $id",
        derivationPath = "m/84'/0'/0'",
        masterFingerprint = "fp-$id",
        hasPassphrase = hasPassphrase,
        createdAt = 0L
    )

    private fun passphraseWallet(id: String): WalletMetadata {
        wallet.needing += id
        return metadata(id, hasPassphrase = true)
    }

    private fun CharArray.zeroed() = all { it == '\u0000' }

    /** The text changes, and Home is told. */
    private fun type(text: String, item: WalletMetadata) {
        field.text = text
        opener.typed(item)
    }

    /** Opens [item] with [text] typed, whatever was said of it. */
    private fun open(item: WalletMetadata, text: String = field.text) {
        field.text = text
        opener.open(item)
    }

    /** The typing pauses, for as long as a check takes. */
    private fun pause() {
        val taken = field.copies.size
        loop.advanceBy(150)
        assertEquals("one copy for the check", taken + 1, field.copies.size)
        loop.runUntil { field.copies.last().zeroed() }
    }

    /** Home is covered or left: its work ends, then its field is wiped. */
    private fun leaveHome() {
        home.cancel()
        type("", metadata("a"))
    }

    private fun showHomeAgain() {
        home = Scope(loop)
        opener = opener(home)
    }

    // ==================== Nothing to ask ====================

    @Test
    fun aWalletThatNeedsNothingOpensWithoutAsking() {
        open(metadata("plain"))

        assertEquals(listOf("plain"), ready)
        assertEquals(0, field.asked)
        assertTrue(wallet.entered.isEmpty())
        assertTrue("nothing is read from the field", field.copies.isEmpty())
    }

    // ==================== A wallet with a passphrase ====================

    @Test
    fun aPassphraseWalletOpensAfterItsPassphraseIsEntered() {
        val a = passphraseWallet("a")
        open(a)

        assertEquals("the field gets the cursor", 1, field.asked)
        assertEquals("and nothing is wrong yet", listOf(""), field.said)
        assertTrue(ready.isEmpty())

        open(a, "secret")

        assertEquals(listOf("a" to "secret"), wallet.entered)
        assertEquals(listOf("a"), ready)
        assertEquals(1, field.asked)
    }

    @Test
    fun anEmptyFieldIsNoAnswer() {
        open(passphraseWallet("a"), "")

        assertTrue(wallet.given.isEmpty())
        assertTrue(ready.isEmpty())
    }

    @Test
    fun leavingHomeOpensNothing() {
        val a = passphraseWallet("a")
        type("secret", a)

        leaveHome()
        open(a, "secret")
        loop.advanceBy(1000)

        assertTrue(wallet.entered.isEmpty())
        assertTrue(ready.isEmpty())
        assertTrue("no copy is taken any more", field.copies.isEmpty())
    }

    @Test
    fun theWalletOpensOnlyOnceItsPassphraseIsInPlace() {
        val gate = OneShot<Unit>().also { wallet.enterGate = it }
        open(passphraseWallet("a"), "secret")

        assertTrue("opening now would use the wrong seed", ready.isEmpty())

        gate.complete(Unit)
        assertEquals(listOf("a"), ready)
    }

    @Test
    fun aSecondTapChangesNothing() {
        val gate = OneShot<Unit>().also { wallet.enterGate = it }
        val keys = OneShot<Unit>().also { loadGate = it }
        val a = passphraseWallet("a")

        open(a, "secret")
        open(a, "secret")
        gate.complete(Unit)
        assertEquals(listOf("a"), ready)
        // While its keys load
        open(a, "secret")
        keys.complete(Unit)

        assertEquals(listOf("a" to "secret"), wallet.entered)
        assertEquals(listOf("a"), ready)
        assertEquals("a tap that does nothing takes no copy", 1, field.copies.size)
    }

    @Test
    fun aSecondTapOnAWalletWithoutAPassphraseChangesNothing() {
        val keys = OneShot<Unit>().also { loadGate = it }
        open(metadata("plain"))
        open(metadata("plain"))
        keys.complete(Unit)

        assertEquals(listOf("plain"), ready)
    }

    @Test
    fun anUnreadableKeyOpensNothing() {
        wallet.readable = false
        val a = passphraseWallet("a")

        type("secret", a)
        pause()
        assertEquals("the check has nothing to say", listOf(""), field.said)
        open(a)

        assertEquals("the refusal says why", listOf("", "unreadable"), field.said)
        assertTrue(ready.isEmpty())
    }

    // ==================== A passphrase that opens another wallet ====================

    @Test
    fun aPassphraseThatGivesAnotherFingerprintIsRefusedAndCanBeCorrected() {
        wallet.wrong += "secrte"
        val a = passphraseWallet("a")
        type("secrte", a)

        open(a)

        assertTrue(ready.isEmpty())
        assertTrue(wallet.entered.isEmpty())
        assertEquals("secrte", field.text)
        assertEquals(listOf("", "mismatch: secrte"), field.said)
        loop.advanceBy(1000)
        assertEquals("the check that was due would take the refusal back", 1, field.copies.size)

        type("secret", a)
        assertEquals("a change takes the refusal back", listOf("", "mismatch: secrte", ""), field.said)
        open(a)

        assertEquals(listOf("a" to "secret"), wallet.entered)
        assertEquals(listOf("a"), ready)
    }

    @Test
    fun leavingHomeAfterARefusedPassphraseOpensNothing() {
        wallet.wrong += "secrte"
        open(passphraseWallet("a"), "secrte")

        leaveHome()

        assertEquals(listOf("", "mismatch: secrte", ""), field.said)
        assertTrue(ready.isEmpty())
    }

    @Test
    fun aRefusalOfATextThatHasChangedSinceIsNotSaid() {
        val gate = OneShot<Unit>().also { wallet.enterGate = it }
        wallet.wrong += "secrte"
        val a = passphraseWallet("a")
        open(a, "secrte")
        type("secret", a)

        gate.complete(Unit)

        assertEquals(listOf(""), field.said)
        assertTrue(ready.isEmpty())
    }

    /** Deriving a seed from it would throw. */
    @Test
    fun aPassphraseThatBreaksARuleIsRefusedBeforeTheWalletGetsIt() {
        open(passphraseWallet("a"), "secret ")

        assertEquals(listOf("", SeedTextRules.PASSPHRASE_EDGE_SPACE), field.said)
        assertTrue(wallet.given.isEmpty())
        assertTrue(ready.isEmpty())
        assertTrue(field.copies.single().zeroed())
    }

    // ==================== What is said while typing ====================

    @Test
    fun thePassphraseIsCheckedOnceTheTypingPauses() {
        val a = passphraseWallet("a")
        type("s", a)
        loop.advanceBy(149)
        type("secret", a)
        loop.advanceBy(149)
        assertTrue("no copy while the typing goes on", field.copies.isEmpty())

        loop.advanceBy(1)
        loop.runUntil { field.said.last() == "matches" }

        assertEquals("only what was there at the pause", listOf("secret"), wallet.checked)
        assertEquals(listOf("", "matches"), field.said)
        assertTrue("the check opens nothing", ready.isEmpty())
    }

    @Test
    fun anotherFingerprintIsNotSaidWhileTyping() {
        wallet.wrong += "secr"
        type("secr", passphraseWallet("a"))
        pause()

        assertEquals(listOf("secr"), wallet.checked)
        assertEquals(listOf(""), field.said)
    }

    @Test
    fun aBrokenRuleIsSaidWhileTyping() {
        type("sécret", passphraseWallet("a"))
        pause()

        assertEquals(listOf("", SeedTextRules.PASSPHRASE_NOT_ASCII), field.said)
        assertTrue(wallet.checked.isEmpty())
    }

    @Test
    fun aChangeTakesBackAtOnceWhatWasSaid() {
        val a = passphraseWallet("a")
        type("secret", a)
        pause()
        assertEquals("matches", field.said.last())

        type("secrets", a)

        assertEquals(listOf("", "matches", ""), field.said)
    }

    @Test
    fun aCheckOfATextThatHasChangedSinceSaysNothing() {
        wallet.wrong += "secrets"
        val a = passphraseWallet("a")
        val gate = CountDownLatch(1).also { wallet.checkGate = it }
        type("secret", a)
        loop.advanceBy(150)
        wallet.checking.await()

        type("secrets", a)
        gate.countDown()
        loop.runUntil { field.copies.size == 2 && field.copies.all { it.zeroed() } }

        assertEquals(listOf("secret", "secrets"), wallet.checked)
        assertEquals("the first gives the fingerprint, but it is gone", listOf(""), field.said)
    }

    // ==================== Home comes and goes ====================

    @Test
    fun aRequestDroppedWhileApplyingAPassphraseNeverOpens() {
        val gate = OneShot<Unit>().also { wallet.enterGate = it }
        open(passphraseWallet("a"), "secret")
        leaveHome()
        showHomeAgain()
        open(metadata("plain"))

        gate.complete(Unit)

        assertEquals(listOf("plain"), ready)
    }

    @Test
    fun aRequestDroppedAsHomeGoesChangesNothingWhenHomeIsBack() {
        val dispatcher = NewestFirst()
        val a = passphraseWallet("a")
        val gate = OneShot<Unit>().also { wallet.enterGate = it }
        wallet.wrong += "secrte"
        val first = Scope(dispatcher)
        field.text = "secrte"
        opener(first).open(a)
        dispatcher.runAll()
        first.cancel()

        // Home again, before what it had begun has cleaned up
        wallet.enterGate = null
        field.text = "secret"
        opener(Scope(dispatcher)).open(a)
        dispatcher.runAll()
        gate.complete(Unit)
        dispatcher.runAll()

        assertEquals(listOf("a"), ready)
        assertEquals("the first is not heard of again", listOf(""), field.said)
        assertTrue(field.copies.all { it.zeroed() })
    }

    @Test
    fun theSameWalletCanBeOpenedAfterHomeWasLeft() {
        val a = passphraseWallet("a")
        type("secr", a)
        leaveHome()

        showHomeAgain()
        open(a, "secret")

        assertEquals(listOf("a"), ready)
    }

    // ==================== The passphrase arrays ====================

    @Test
    fun theAnswerIsZeroedOnceAppliedAcceptedOrRefused() {
        wallet.wrong += "secrte"
        val a = passphraseWallet("a")
        open(a, "secrte")
        open(a, "secret")

        assertEquals("read intact by the wallet", listOf("secrte", "secret"), wallet.readAs)
        assertEquals("a fresh copy each time", 2, field.copies.size)
        for ((copy, given) in field.copies.zip(wallet.given)) assertSame("the only copy", copy, given)
        assertTrue(field.copies.all { it.zeroed() })
    }

    @Test
    fun theAnswerIsZeroedBeforeTheKeysLoad() {
        loadGate = OneShot()
        open(passphraseWallet("a"), "secret")

        assertEquals(listOf("a"), ready)
        assertTrue(field.copies.single().zeroed())
    }

    @Test
    fun anAnswerIsZeroedWhenHomeGoesWhileItIsApplied() {
        wallet.enterGate = OneShot()
        open(passphraseWallet("a"), "secret")
        assertEquals("secret", String(field.copies.single()))

        leaveHome()

        assertTrue(field.copies.single().zeroed())
        assertTrue(ready.isEmpty())
    }

    @Test
    fun anAnswerIsZeroedWhenApplyingItFails() {
        val failing = object : WalletPassphrases by wallet {
            override suspend fun setSessionPassphrase(walletId: String, passphrase: CharArray): String? = error("storage")
        }
        field.text = "secret"
        WalletOpener(failing, Scope(loop), field) { ready += it.id }.open(passphraseWallet("a"))

        assertEquals("storage", crashes.drain().single().message)
        assertTrue(field.copies.single().zeroed())
        assertTrue(ready.isEmpty())
    }

    @Test
    fun aCheckedCopyIsZeroedAlsoWhenHomeGoesMeanwhile() {
        val gate = CountDownLatch(1).also { wallet.checkGate = it }
        type("secret", passphraseWallet("a"))
        loop.advanceBy(150)
        wallet.checking.await()
        assertEquals("secret", String(field.copies.single()))

        leaveHome()
        gate.countDown()
        loop.runUntil { field.copies.single().zeroed() }

        assertEquals("the check read it intact", listOf("secret"), wallet.checked)
        assertEquals(listOf(""), field.said)
    }

    @Test
    fun theKeysAreLoadedOnTheMainThreadAfterThePassphraseWasAppliedOffIt() {
        val mainThread = Thread.currentThread()
        val slow = object : WalletPassphrases by wallet {
            override suspend fun setSessionPassphrase(walletId: String, passphrase: CharArray): String? =
                withContext(Dispatch.background) { null }
        }
        field.text = "secret"
        var readyThread: Thread? = null
        WalletOpener(slow, Scope(loop), field) { readyThread = Thread.currentThread() }.open(passphraseWallet("a"))
        loop.runUntil { readyThread != null }
        assertSame(mainThread, readyThread)
    }
}
