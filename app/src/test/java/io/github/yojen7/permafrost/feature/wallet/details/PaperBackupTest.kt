package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.View
import android.view.ViewTreeObserver
import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.PaperBackupResult
import io.github.yojen7.permafrost.domain.service.bitcoin.sameEntropy
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen
import io.github.yojen7.permafrost.navigation.ScreenStack
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Matching, mismatching and ownership of the paper-backup check's words and entropy. */
class PaperBackupTest {

    private fun entropy(words: List<String>): ByteArray {
        val indexes = IntArray(words.size) { MnemonicCode.englishWordlist.indexOf(words[it]) }
        return try {
            checkNotNull(Bip39Seed.entropy(indexes)) { words.joinToString(" ") }
        } finally {
            indexes.fill(0)
        }
    }

    private fun allWords(): List<List<String>> =
        Bip39Vectors.english.map { it.words } + KatKit.wallets.map { it.mnemonic.split(" ") }

    private fun ByteArray.zeroed() = all { it == 0.toByte() }
    private fun CharArray.zeroed() = all { it == '\u0000' }

    @Test
    fun `every BIP-39 vector and KAT wallet matches its own words`() {
        assertEquals(24, Bip39Vectors.english.size)
        for (vector in Bip39Vectors.english) {
            val stored = vector.entropy.copyOf()
            val check = PaperBackupCheck({ entered ->
                if (sameEntropy(entered, stored)) PaperBackupResult.MATCH else PaperBackupResult.MISMATCH
            })
            check.seed.expected = vector.words.size
            vector.words.forEach(check.seed::add)
            assertTrue(vector.mnemonic, check.valid)
            check.check()
            assertEquals(vector.mnemonic, PaperBackupResult.MATCH, check.result)
        }
        for (wallet in KatKit.wallets) {
            val words = wallet.mnemonic.split(" ")
            val stored = entropy(words)
            val check = PaperBackupCheck({ entered ->
                if (sameEntropy(entered, stored)) PaperBackupResult.MATCH else PaperBackupResult.MISMATCH
            })
            check.seed.expected = words.size
            words.forEach(check.seed::add)
            assertTrue(wallet.id, check.valid)
            check.check()
            assertEquals(wallet.id, PaperBackupResult.MATCH, check.result)
        }
    }

    @Test
    fun `one substituted word and a changed order mismatch for valid 12 and 24 word seeds`() {
        val cases = allWords().filter { it.size == 12 || it.size == 24 }
        assertTrue(cases.any { it.size == 12 } && cases.any { it.size == 24 })
        for (words in cases) {
            val original = entropy(words)
            val first = words.dropLast(1)
            val indexes = IntArray(first.size) { MnemonicCode.englishWordlist.indexOf(first[it]) }
            val replacement = try {
                Bip39Seed.lastWords(indexes).first { it != words.last() }
            } finally {
                indexes.fill(0)
            }
            val substituted = entropy(first + replacement)
            assertFalse(words.joinToString(" "), sameEntropy(original, substituted))

            val pair = (0 until words.size - 1).asSequence().flatMap { a ->
                (a + 1 until words.size - 1).asSequence().map { b -> a to b }
            }.firstOrNull { (a, b) -> words[a] != words[b] }
            if (pair != null) {
                val reordered = words.toMutableList()
                val word = reordered[pair.first]
                reordered[pair.first] = reordered[pair.second]
                reordered[pair.second] = word
                val prefix = reordered.dropLast(1)
                val prefixIndexes = IntArray(prefix.size) { MnemonicCode.englishWordlist.indexOf(prefix[it]) }
                val last = try {
                    Bip39Seed.lastWords(prefixIndexes).first()
                } finally {
                    prefixIndexes.fill(0)
                }
                assertFalse(words.joinToString(" "), sameEntropy(original, entropy(prefix + last)))
            }
        }
    }

    @Test
    fun `a wrong length mismatches and still scans the longer array in full`() {
        for (words in allWords().filter { it.size == 12 || it.size == 24 }) {
            val original = entropy(words)
            val wrong = ByteArray(if (original.size == 16) 32 else 16) { 1 }
            val enteredReads = ArrayList<Int>()
            val storedReads = ArrayList<Int>()
            assertFalse(sameEntropy(original, wrong) { bytes, index ->
                val reads = if (bytes === original) enteredReads else storedReads
                reads += index
                if (index < bytes.size) bytes[index] else 0
            })
            val expected = (0 until maxOf(original.size, wrong.size)).toList()
            assertEquals(expected, enteredReads)
            assertEquals(expected, storedReads)
        }
    }

    @Test
    fun `zero-padded 12-word and 24-word seeds mismatch in both directions`() {
        val twelveWords = ("abandon ".repeat(11) + "about").split(" ")
        val twentyFourWords = ("abandon ".repeat(23) + "art").split(" ")
        val twelve = entropy(twelveWords)
        val twentyFour = entropy(twentyFourWords)
        assertTrue(twelve.size == 16 && twelve.zeroed())
        assertTrue(twentyFour.size == 32 && twentyFour.zeroed())

        for ((a, b) in listOf(twelve to twentyFour, twentyFour to twelve)) {
            assertFalse(sameEntropy(a, b))
            val aReads = ArrayList<Int>()
            val bReads = ArrayList<Int>()
            assertFalse(sameEntropy(a, b) { bytes, index ->
                val reads = if (bytes === a) aReads else bReads
                reads += index
                if (index < bytes.size) bytes[index] else 0
            })
            assertEquals((0 until 32).toList(), aReads)
            assertEquals((0 until 32).toList(), bReads)
        }

        val stored24 = buildStored("Zero 24", twentyFour)
        val (wallet24, _) = openWallet(stored24)
        assertEquals(PaperBackupResult.MISMATCH, wallet24.matchesPaperBackup(twelve.copyOf()))
        assertEquals(PaperBackupResult.MATCH, wallet24.matchesPaperBackup(twentyFour.copyOf()))

        val stored12 = buildStored("Zero 12", twelve)
        val (wallet12, _) = openWallet(stored12)
        assertEquals(PaperBackupResult.MISMATCH, wallet12.matchesPaperBackup(twentyFour.copyOf()))
        assertEquals(PaperBackupResult.MATCH, wallet12.matchesPaperBackup(twelve.copyOf()))
    }

    @Test
    fun `validation zeroes its temporary entropy copy before show runs`() {
        val vector = Bip39Vectors.english[1]
        assertTrue(vector.entropy.any { it != 0.toByte() })
        var captured: ByteArray? = null
        var sawValidInShow = false
        val check = PaperBackupCheck(
            matchesStored = { PaperBackupResult.MATCH },
            onValidationEntropy = {
                assertFalse("validation entropy must be non-zero when captured", it.zeroed())
                captured = it
            },
        )
        check.attach {
            if (check.valid) {
                sawValidInShow = true
                assertNotNull(captured)
                assertTrue("validation entropy must be zeroed before show", captured!!.zeroed())
            }
        }
        check.seed.expected = vector.words.size
        vector.words.forEach(check.seed::add)
        assertTrue(check.valid)
        assertTrue(sawValidInShow)
        assertNotNull(captured)
        assertTrue(captured!!.zeroed())
    }

    @Test
    fun `a first or last byte difference never shortens the full-length scan`() {
        for (size in listOf(16, 32)) {
            val entered = ByteArray(size) { (it + 1).toByte() }
            for (last in listOf(false, true)) {
                val stored = entered.copyOf().also { it[if (last) size - 1 else 0] = 99 }
                val enteredReads = ArrayList<Int>()
                val storedReads = ArrayList<Int>()
                assertFalse(sameEntropy(entered, stored) { bytes, index ->
                    val reads = if (bytes === entered) enteredReads else storedReads
                    reads += index
                    if (index < bytes.size) bytes[index] else 0
                })
                assertEquals((0 until 32).toList(), enteredReads)
                assertEquals((0 until 32).toList(), storedReads)
            }
            val equalEntered = ArrayList<Int>()
            val equalStored = ArrayList<Int>()
            val copy = entered.copyOf()
            assertTrue(sameEntropy(entered, copy) { bytes, index ->
                val reads = if (bytes === entered) equalEntered else equalStored
                reads += index
                if (index < bytes.size) bytes[index] else 0
            })
            assertEquals((0 until 32).toList(), equalEntered)
            assertEquals((0 until 32).toList(), equalStored)
            assertTrue(sameEntropy(entered, copy))
        }
    }

    @Test
    fun `an exception during check still zeroes entered entropy and wipes the words`() {
        val vector = Bip39Vectors.english[1]
        var entered: ByteArray? = null
        val check = PaperBackupCheck({ given ->
            entered = given
            throw IllegalStateException("storage failure")
        })
        check.seed.expected = vector.words.size
        vector.words.forEach(check.seed::add)
        val taken = check.seed.words.toList()

        val thrown = runCatching { check.check() }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException)
        assertNull(check.result)
        assertNotNull(entered)
        assertTrue(entered!!.zeroed())
        assertTrue(taken.all { it.zeroed() })
        assertTrue(check.seed.words.isEmpty())
        assertTrue(check.seed.typed.zeroed())
    }

    @Test
    fun `match and mismatch zero the typed words and both entropy copies before the result`() {
        val vectorA = Bip39Vectors.english[1]
        val vectorB = Bip39Vectors.english[2]
        assertTrue(vectorA.entropy.any { it != 0.toByte() })
        assertTrue(vectorB.entropy.any { it != 0.toByte() })
        for (matches in listOf(true, false)) {
            val storedWallet = buildStored("Wallet", if (matches) vectorA.entropy else vectorB.entropy)
            val (wallet, session) = openWallet(storedWallet)
            session.lastCopy = null
            var entered: ByteArray? = null
            var validationEntropy: ByteArray? = null
            val check = PaperBackupCheck(
                matchesStored = { given ->
                    entered = given
                    wallet.matchesPaperBackup(given)
                },
                onValidationEntropy = { validationEntropy = it },
            )
            check.seed.expected = vectorA.words.size
            vectorA.words.forEach(check.seed::add)
            val taken = check.seed.words.toList()
            assertTrue(taken.none { it.zeroed() })
            assertNotNull(validationEntropy)
            assertTrue(validationEntropy!!.zeroed())

            var sawResult = false
            check.attach {
                if (check.result != null) {
                    sawResult = true
                    assertTrue("taken words must be zero when show first sees a result", taken.all { it.zeroed() })
                    assertTrue("typed buffer must be zero when show first sees a result", check.seed.typed.zeroed())
                    assertTrue("seed words must be empty when show first sees a result", check.seed.words.isEmpty())
                    assertNotNull(entered)
                    assertTrue("entered entropy must be zero when show first sees a result", entered!!.zeroed())
                    assertNotNull(session.lastCopy)
                    assertTrue("stored entropy must be zero when show first sees a result", session.lastCopy!!.zeroed())
                }
            }
            assertFalse(sawResult)

            check.check()

            assertTrue(sawResult)
            assertEquals(if (matches) PaperBackupResult.MATCH else PaperBackupResult.MISMATCH, check.result)

            // Editing after a result starts with empty words and clears the displayed result
            check.seed.type('a')
            assertNull(check.result)
            assertTrue(check.seed.words.isEmpty())
            assertEquals(1, check.seed.typedLength)
            check.close()
        }
    }

    @Test
    fun `leaving the screen zeroes taken words and the current letters`() {
        val screen = PaperBackupScreen(Wallet(Sessions()), DialogRegistry(), onBack = {})
        screen.model.seed.add("abandon")
        screen.model.seed.type('z')
        val taken = screen.model.seed.words.toList()
        val typed = screen.model.seed.typed

        screen.removed()

        assertTrue(taken.all { it.zeroed() })
        assertTrue(typed.zeroed())
        assertEquals(0, screen.model.seed.typedLength)
    }

    @Test
    fun `leaving the screen right after a result removes the layout listener and cancels the pending post`() {
        class FakeObserver(override var isAlive: Boolean = true) : ResultReveal.LayoutObserver {
            val listeners = ArrayList<ViewTreeObserver.OnGlobalLayoutListener>()
            override fun add(listener: ViewTreeObserver.OnGlobalLayoutListener) {
                check(isAlive)
                listeners += listener
            }
            override fun remove(listener: ViewTreeObserver.OnGlobalLayoutListener) {
                check(isAlive)
                listeners -= listener
            }
        }

        val vector = Bip39Vectors.english[1]
        val (wallet, _) = openWallet(buildStored("Wallet", vector.entropy))
        val base = object : Screen(Route.WALLET_DETAILS) {
            override fun createView(context: Context): View = error("unused")
        }

        // Case 1: leave before the next layout, even if the view's observer changes on detach
        run {
            val addedObserver = FakeObserver()
            var currentObserver = addedObserver
            val pendingPosts = ArrayList<Runnable>()
            var scrolls = 0
            val screen = PaperBackupScreen(wallet, DialogRegistry(), onBack = {})
            screen.attachReveal(
                ResultReveal(
                    observer = { currentObserver },
                    post = { pendingPosts += it },
                    cancelPost = { pendingPosts -= it },
                    scrollToResult = { scrolls++ },
                ),
            )
            val stack = ScreenStack(sessionActive = { true }, display = {})
            stack.resetTo(base)
            stack.push(screen)

            screen.model.seed.expected = vector.words.size
            vector.words.forEach(screen.model.seed::add)
            screen.model.check()
            assertEquals(PaperBackupResult.MATCH, screen.model.result)
            assertEquals(1, addedObserver.listeners.size)
            assertTrue(pendingPosts.isEmpty())

            val registered = addedObserver.listeners.single()
            // Simulate detach returning a different observer while the window's observer stays alive
            currentObserver = FakeObserver()
            assertTrue(stack.pop())

            assertTrue("listener must be removed from the observer it was added to", addedObserver.listeners.isEmpty())
            assertTrue(currentObserver.listeners.isEmpty())
            assertTrue(pendingPosts.isEmpty())
            registered.onGlobalLayout()
            assertEquals(0, scrolls)
            assertTrue(pendingPosts.isEmpty())
        }

        // Case 2: leave right after onGlobalLayout queues the post, before the runnable runs
        run {
            val addedObserver = FakeObserver()
            val pendingPosts = ArrayList<Runnable>()
            var scrolls = 0
            val screen = PaperBackupScreen(wallet, DialogRegistry(), onBack = {})
            screen.attachReveal(
                ResultReveal(
                    observer = { addedObserver },
                    post = { pendingPosts += it },
                    cancelPost = { pendingPosts -= it },
                    scrollToResult = { scrolls++ },
                ),
            )
            val stack = ScreenStack(sessionActive = { true }, display = {})
            stack.resetTo(base)
            stack.push(screen)

            screen.model.seed.expected = vector.words.size
            vector.words.forEach(screen.model.seed::add)
            screen.model.check()
            assertEquals(PaperBackupResult.MATCH, screen.model.result)
            assertEquals(1, addedObserver.listeners.size)

            addedObserver.listeners.single().onGlobalLayout()
            assertTrue("listener removes itself on layout", addedObserver.listeners.isEmpty())
            assertEquals(1, scrolls)
            assertEquals(1, pendingPosts.size)

            val posted = pendingPosts.single()
            assertTrue(stack.pop())

            assertTrue("pending scroll.post must be cancelled on remove", pendingPosts.isEmpty())
            posted.run()
            assertEquals("a cancelled runnable must not scroll if invoked late", 1, scrolls)
        }
    }

    @Test
    fun `a lock mid-entry removes the screen and zeroes its words`() {
        val sessions = Sessions()
        val wallet = Wallet(sessions)
        val session = Session(ByteArray(16) { 2 })
        assertTrue(sessions.open(session, sessions.generation()))
        val screen = PaperBackupScreen(wallet, DialogRegistry(), onBack = {})
        val stack = ScreenStack(sessionActive = { sessions.isActive.value }, display = {})
        stack.push(screen)
        screen.model.seed.add("abandon")
        screen.model.seed.type('z')
        val taken = screen.model.seed.words.toList()
        val typed = screen.model.seed.typed

        sessions.close()
        stack.endSession()

        assertEquals(0, stack.depth)
        assertTrue(taken.all { it.zeroed() })
        assertTrue(typed.zeroed())
    }

    @Test
    fun `Wallet returns match, mismatch, or unavailable based on session and active wallet`() {
        val vector = Bip39Vectors.english[1]
        val stored = WalletCreationManager.buildWallet(
            BitcoinService(), "Wallet A", vector.entropy.copyOf(),
            DerivationPaths.forNetwork(testnet = true), passphrase = CharArray(0), accountNumber = 0,
        )!!
        val other = WalletCreationManager.buildWallet(
            BitcoinService(), "Wallet B", Bip39Vectors.english[2].entropy.copyOf(),
            DerivationPaths.forNetwork(testnet = true), passphrase = CharArray(0), accountNumber = 0,
        )!!
        val sessions = Sessions()
        val wallet = Wallet(sessions)

        // No session open
        assertEquals(PaperBackupResult.UNAVAILABLE, wallet.matchesPaperBackup(vector.entropy.copyOf()))

        // Open session, but no active wallet yet
        val session = Session(stored.entropy.copyOf(), stored.metadata)
        assertTrue(sessions.open(session, sessions.generation()))
        assertEquals(PaperBackupResult.UNAVAILABLE, wallet.matchesPaperBackup(vector.entropy.copyOf()))
        assertNull(session.lastCopy)

        // Active wallet open: match and mismatch
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id, showLoading = false) })
        assertEquals(PaperBackupResult.MATCH, wallet.matchesPaperBackup(vector.entropy.copyOf()))
        assertNotNull(session.lastCopy)
        assertTrue(session.lastCopy!!.zeroed())
        assertEquals(PaperBackupResult.MISMATCH, wallet.matchesPaperBackup(other.entropy.copyOf()))
        assertTrue(session.lastCopy!!.zeroed())

        // Session's wallet is not the active one (different wallet id or missing metadata)
        session.lastCopy = null
        session.currentMetadata = other.metadata
        assertEquals(PaperBackupResult.UNAVAILABLE, wallet.matchesPaperBackup(other.entropy.copyOf()))
        assertNull(session.lastCopy)
        session.currentMetadata = null
        assertEquals(PaperBackupResult.UNAVAILABLE, wallet.matchesPaperBackup(vector.entropy.copyOf()))
        assertNull(session.lastCopy)

        // Entropy cannot be read
        session.currentMetadata = stored.metadata
        session.readable = false
        assertEquals(PaperBackupResult.UNAVAILABLE, wallet.matchesPaperBackup(vector.entropy.copyOf()))
        assertNull(session.lastCopy)
        session.readable = true

        // Active wallet unloaded while session stays open
        wallet.unload(keepList = true)
        assertEquals(PaperBackupResult.UNAVAILABLE, wallet.matchesPaperBackup(vector.entropy.copyOf()))
        assertNull(session.lastCopy)

        // Closed session
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id, showLoading = false) })
        sessions.close()
        assertEquals(PaperBackupResult.UNAVAILABLE, wallet.matchesPaperBackup(vector.entropy.copyOf()))
    }

    @Test
    fun `unavailable shows no result, wipes entered words, and lets session end remove the screen`() {
        val vector = Bip39Vectors.english[1]
        val stored = WalletCreationManager.buildWallet(
            BitcoinService(), "Wallet A", vector.entropy.copyOf(),
            DerivationPaths.forNetwork(testnet = true), passphrase = CharArray(0), accountNumber = 0,
        )!!
        val sessions = Sessions()
        val wallet = Wallet(sessions)
        val session = Session(stored.entropy.copyOf(), stored.metadata)
        assertTrue(sessions.open(session, sessions.generation()))
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id, showLoading = false) })

        val screen = PaperBackupScreen(wallet, DialogRegistry(), onBack = {})
        val stack = ScreenStack(sessionActive = { sessions.isActive.value }, display = {})
        stack.push(screen)
        screen.model.seed.expected = vector.words.size
        vector.words.forEach(screen.model.seed::add)
        val taken = screen.model.seed.words.toList()

        // Session ends before stack.endSession() runs; Check sees unavailable, wipes, shows no result
        sessions.close()
        screen.model.check()
        assertNull(screen.model.result)
        assertTrue(taken.all { it.zeroed() })
        assertTrue(screen.model.seed.words.isEmpty())
        assertTrue(screen.model.seed.typed.zeroed())
        assertFalse(screen.model.valid)

        stack.endSession()
        assertEquals(0, stack.depth)

        var entered: ByteArray? = null
        val check = PaperBackupCheck({ given ->
            entered = given
            PaperBackupResult.UNAVAILABLE
        })
        check.seed.expected = vector.words.size
        vector.words.forEach(check.seed::add)
        val enteredTaken = check.seed.words.toList()
        check.check()
        assertNull(check.result)
        assertNotNull(entered)
        assertTrue(entered!!.zeroed())
        assertTrue(enteredTaken.all { it.zeroed() })
        assertTrue(check.seed.typed.zeroed())
    }

    @Test
    fun `backup check layout marks word count, checksum message and result accessibilityDataSensitive`() {
        val layout = File("src/main/res/layout/screen_backup_check.xml")
        assertTrue("run from app project dir: ${layout.absolutePath}", layout.isFile)
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(layout)
        val androidNs = "http://schemas.android.com/apk/res/android"
        val byId = HashMap<String, Element>()
        val all = doc.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val el = all.item(i) as Element
            val id = el.getAttributeNS(androidNs, "id")
            if (id.isNotEmpty()) byId[id] = el
        }
        for (id in listOf("@+id/backup_check_word_count", "@+id/backup_check_invalid", "@+id/backup_check_result")) {
            val el = byId[id]
            assertNotNull("missing $id", el)
            assertEquals(id, "yes", el!!.getAttributeNS(androidNs, "accessibilityDataSensitive"))
        }
    }

    @Test
    fun `Wallet matches non-zero 12 and 24 word wallets, mismatches another wallet of the same length, and zeroes stored copies`() {
        val twelveA = Bip39Vectors.english[1]
        val twelveB = Bip39Vectors.english[2]
        val twentyFourA = Bip39Vectors.english[9]
        val twentyFourB = Bip39Vectors.english[10]
        assertEquals(16, twelveA.entropy.size)
        assertEquals(16, twelveB.entropy.size)
        assertEquals(32, twentyFourA.entropy.size)
        assertEquals(32, twentyFourB.entropy.size)
        assertTrue(twelveA.entropy.any { it != 0.toByte() })
        assertTrue(twelveB.entropy.any { it != 0.toByte() })
        assertTrue(twentyFourA.entropy.any { it != 0.toByte() })
        assertTrue(twentyFourB.entropy.any { it != 0.toByte() })

        val (wallet12A, session12A) = openWallet(buildStored("12A", twelveA.entropy))
        val (wallet12B, session12B) = openWallet(buildStored("12B", twelveB.entropy))
        session12A.lastCopy = null
        assertEquals(PaperBackupResult.MATCH, wallet12A.matchesPaperBackup(twelveA.entropy.copyOf()))
        assertNotNull(session12A.lastCopy)
        assertTrue(session12A.lastCopy!!.zeroed())
        session12A.lastCopy = null
        assertEquals(PaperBackupResult.MISMATCH, wallet12A.matchesPaperBackup(twelveB.entropy.copyOf()))
        assertNotNull(session12A.lastCopy)
        assertTrue(session12A.lastCopy!!.zeroed())
        session12A.lastCopy = null
        assertEquals(PaperBackupResult.MISMATCH, wallet12A.matchesPaperBackup(ByteArray(16)))
        assertNotNull(session12A.lastCopy)
        assertTrue(session12A.lastCopy!!.zeroed())

        session12B.lastCopy = null
        assertEquals(PaperBackupResult.MATCH, wallet12B.matchesPaperBackup(twelveB.entropy.copyOf()))
        assertTrue(session12B.lastCopy!!.zeroed())
        session12B.lastCopy = null
        assertEquals(PaperBackupResult.MISMATCH, wallet12B.matchesPaperBackup(twelveA.entropy.copyOf()))
        assertTrue(session12B.lastCopy!!.zeroed())

        val (wallet24A, session24A) = openWallet(buildStored("24A", twentyFourA.entropy))
        val (wallet24B, session24B) = openWallet(buildStored("24B", twentyFourB.entropy))
        session24A.lastCopy = null
        assertEquals(PaperBackupResult.MATCH, wallet24A.matchesPaperBackup(twentyFourA.entropy.copyOf()))
        assertNotNull(session24A.lastCopy)
        assertTrue(session24A.lastCopy!!.zeroed())
        session24A.lastCopy = null
        assertEquals(PaperBackupResult.MISMATCH, wallet24A.matchesPaperBackup(twentyFourB.entropy.copyOf()))
        assertNotNull(session24A.lastCopy)
        assertTrue(session24A.lastCopy!!.zeroed())
        session24A.lastCopy = null
        assertEquals(PaperBackupResult.MISMATCH, wallet24A.matchesPaperBackup(twelveA.entropy.copyOf()))
        assertNotNull(session24A.lastCopy)
        assertTrue(session24A.lastCopy!!.zeroed())
        session24A.lastCopy = null
        assertEquals(PaperBackupResult.MISMATCH, wallet24A.matchesPaperBackup(ByteArray(16)))
        assertNotNull(session24A.lastCopy)
        assertTrue(session24A.lastCopy!!.zeroed())

        session24B.lastCopy = null
        assertEquals(PaperBackupResult.MATCH, wallet24B.matchesPaperBackup(twentyFourB.entropy.copyOf()))
        assertTrue(session24B.lastCopy!!.zeroed())
        session24B.lastCopy = null
        assertEquals(PaperBackupResult.MISMATCH, wallet24B.matchesPaperBackup(twentyFourA.entropy.copyOf()))
        assertTrue(session24B.lastCopy!!.zeroed())
    }

    private fun buildStored(name: String, entropy: ByteArray): StoredWallet = WalletCreationManager.buildWallet(
        BitcoinService(), name, entropy.copyOf(),
        DerivationPaths.forNetwork(testnet = true), passphrase = CharArray(0), accountNumber = 0,
    )!!

    private fun openWallet(stored: StoredWallet): Pair<Wallet, Session> {
        val sessions = Sessions()
        val wallet = Wallet(sessions)
        val session = Session(stored.entropy.copyOf(), stored.metadata)
        assertTrue(sessions.open(session, sessions.generation()))
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id, showLoading = false) })
        return wallet to session
    }

    private class Session(
        private val entropy: ByteArray,
        var currentMetadata: WalletMetadata? = null,
    ) : VaultSession {
        private var open = true
        var readable = true
        var lastCopy: ByteArray? = null
        override val isOpen get() = open
        override fun metadata(): WalletMetadata? = if (open) currentMetadata else null
        override fun entropy(): ByteArray? = if (open && readable) entropy.copyOf().also { lastCopy = it } else null
        override fun hasWallet() = open
        override fun saveWallet(wallet: StoredWallet) = false
        override fun updateMetadata(metadata: WalletMetadata) = false
        override fun deleteWallet() = false
        override fun checkPassword(password: CharArray) = false
        override suspend fun changePassword(old: CharArray, new: CharArray) = ChangeResult.Failed
        override fun close() {
            open = false
        }
    }
}
