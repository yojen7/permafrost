package io.github.yojen7.permafrost.feature.wallet.details

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.PaperBackupResult
import io.github.yojen7.permafrost.domain.service.bitcoin.sameEntropy
import io.github.yojen7.permafrost.navigation.ScreenStack
import io.github.yojen7.permafrost.storage.FakeSession
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Matching, mismatching and ownership of the paper-backup check's words and entropy. */
class PaperBackupTest {

    private fun ByteArray.zeroed() = all { it == 0.toByte() }
    private fun CharArray.zeroed() = all { it == '\u0000' }

    @Test
    fun `every BIP-39 vector matches its own words`() {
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
    }

    /** [sameEntropy] of [entered] and [stored], with the indexes it read of each. */
    private fun scan(entered: ByteArray, stored: ByteArray): Triple<Boolean, List<Int>, List<Int>> {
        val enteredReads = ArrayList<Int>()
        val storedReads = ArrayList<Int>()
        val same = sameEntropy(entered, stored) { bytes, index ->
            (if (bytes === entered) enteredReads else storedReads).add(index)
            if (index < bytes.size) bytes[index] else 0
        }
        return Triple(same, enteredReads, storedReads)
    }

    @Test
    fun `a wrong length, a difference in any one byte and a match all scan both arrays in full`() {
        val all = (0 until 32).toList()
        for (size in listOf(16, 32)) {
            val entered = ByteArray(size) { (it + 1).toByte() }
            assertEquals(Triple(false, all, all), scan(entered, ByteArray(48 - size) { 1 }))
            for (at in 0 until size) {
                val stored = entered.copyOf().also { it[at] = 99 }
                assertEquals(Triple(false, all, all), scan(entered, stored))
                assertFalse(sameEntropy(entered, stored))
            }
            assertEquals(Triple(true, all, all), scan(entered, entered.copyOf()))
            assertTrue(sameEntropy(entered, entered.copyOf()))
        }
    }

    @Test
    fun `zero-padded 12-word and 24-word seeds mismatch in both directions`() {
        // The seeds "abandon" 11 times and "about", and "abandon" 23 times and "art"
        val twelve = ByteArray(16)
        val twentyFour = ByteArray(32)
        assertFalse(sameEntropy(twelve, twentyFour))
        assertFalse(sameEntropy(twentyFour, twelve))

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
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })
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
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })
        sessions.close()
        assertEquals(PaperBackupResult.UNAVAILABLE, wallet.matchesPaperBackup(vector.entropy.copyOf()))
    }

    @Test
    fun `unavailable says the check couldn't be made, wipes entered words, and lets session end remove the screen`() {
        val vector = Bip39Vectors.english[1]
        val stored = WalletCreationManager.buildWallet(
            BitcoinService(), "Wallet A", vector.entropy.copyOf(),
            DerivationPaths.forNetwork(testnet = true), passphrase = CharArray(0), accountNumber = 0,
        )!!
        val sessions = Sessions()
        val wallet = Wallet(sessions)
        val session = Session(stored.entropy.copyOf(), stored.metadata)
        assertTrue(sessions.open(session, sessions.generation()))
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })

        val screen = PaperBackupScreen(wallet, DialogRegistry(), onBack = {})
        val stack = ScreenStack(sessionActive = { sessions.isActive.value }, display = {})
        stack.push(screen)
        screen.model.seed.expected = vector.words.size
        vector.words.forEach(screen.model.seed::add)
        val taken = screen.model.seed.words.toList()

        // Session ends before stack.endSession() runs; Check sees unavailable, wipes, and says so
        sessions.close()
        screen.model.check()
        assertEquals(PaperBackupResult.UNAVAILABLE, screen.model.result)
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
        assertEquals(PaperBackupResult.UNAVAILABLE, check.result)
        assertNotNull(entered)
        assertTrue(entered!!.zeroed())
        assertTrue(enteredTaken.all { it.zeroed() })
        assertTrue(check.seed.typed.zeroed())
    }

    @Test
    fun `Wallet matches non-zero 12 and 24 word wallets, mismatches every other entropy, and zeroes stored copies`() {
        val entropies = listOf(1, 2, 9, 10).map { Bip39Vectors.english[it].entropy }
        assertEquals(listOf(16, 16, 32, 32), entropies.map { it.size })
        for (own in entropies) {
            assertTrue(own.any { it != 0.toByte() })
            val (wallet, session) = openWallet(buildStored("w", own))
            for (entered in entropies + listOf(ByteArray(16))) {
                session.lastCopy = null
                val expected = if (entered === own) PaperBackupResult.MATCH else PaperBackupResult.MISMATCH
                assertEquals(expected, wallet.matchesPaperBackup(entered.copyOf()))
                assertTrue(session.lastCopy!!.zeroed())
            }
        }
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
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })
        return wallet to session
    }

    private class Session(private val entropy: ByteArray, var currentMetadata: WalletMetadata? = null) : FakeSession() {
        var readable = true
        var lastCopy: ByteArray? = null
        override fun metadata(): WalletMetadata? = if (open) currentMetadata else null
        override fun entropy(): ByteArray? = if (open && readable) entropy.copyOf().also { lastCopy = it } else null
        override fun hasWallet() = open
    }
}
