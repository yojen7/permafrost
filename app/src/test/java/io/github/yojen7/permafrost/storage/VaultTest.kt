package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.CredentialPrompt
import io.github.yojen7.permafrost.core.storage.DeviceKey
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.Vault.SetupResult
import io.github.yojen7.permafrost.core.storage.Vault.Status
import io.github.yojen7.permafrost.core.storage.Vault.UnlockResult
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.core.storage.VaultFile
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.data.model.WalletMetadata
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class VaultTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var t: TestVault

    @Before
    fun setUp() {
        t = TestVault(tmp.newFolder())
    }

    private fun setup(main: String = MAIN, decoy: String? = null, duress: String? = null): SetupResult =
        runBlocking { t.vault.setUp(main, decoy, duress, t.sessions.generation()) }

    private fun unlock(password: String): UnlockResult = runBlocking { t.vault.unlock(password, t.sessions.generation()) }

    private fun opened(password: String): VaultSession {
        val r = unlock(password)
        assertTrue("$password should open a vault, got $r", r is UnlockResult.Opened)
        return (r as UnlockResult.Opened).session
    }

    private fun lock() = t.sessions.close()

    /** All three vaults, each holding a wallet named after it; locked afterwards. */
    private fun threeVaults() {
        assertTrue(setup(MAIN, DECOY, DURESS) is SetupResult.Done)
        assertTrue(t.sessions.current()!!.saveWallet(wallet("main")))
        lock()
        assertTrue(opened(DECOY).saveWallet(wallet("decoy")))
        lock()
    }

    private fun nameIn(session: VaultSession) = session.metadata()?.name

    @Test
    fun `the file has one size whatever is set up and after every operation`() {
        for (passwords in listOf(listOf(MAIN), listOf(MAIN, DECOY), listOf(MAIN, DECOY, DURESS))) {
            t = TestVault(tmp.newFolder())
            assertTrue(setup(passwords[0], passwords.getOrNull(1), passwords.getOrNull(2)) is SetupResult.Done)
            assertEquals(VaultFile.TAGGED_SIZE, t.file.length().toInt())
            val s = t.sessions.current()!!
            s.saveWallet(wallet("w"))
            assertEquals(VaultFile.TAGGED_SIZE, t.file.length().toInt())
            s.updateMetadata(wallet("w").metadata.copy(name = "renamed"))
            assertEquals(VaultFile.TAGGED_SIZE, t.file.length().toInt())
            runBlocking { s.changePassword(passwords[0], "test-new-pass-1") }
            assertEquals(VaultFile.TAGGED_SIZE, t.file.length().toInt())
            s.deleteWallet()
            lock()
            unlock(WRONG)
            assertEquals(VaultFile.TAGGED_SIZE, t.file.length().toInt())
            opened("test-new-pass-1")
            assertEquals(VaultFile.TAGGED_SIZE, t.file.length().toInt())
        }
        assertEquals(42 + 3 * (12 + 24 * 1024 + 16), VaultFile.FILE_SIZE)
    }

    @Test
    fun `the defaults are the design's`() {
        assertEquals(600_000, Vault.PBKDF2_ITERATIONS)
        assertEquals(10, Vault.MAX_FAILURES)
    }

    @Test
    fun `every attempt costs one PBKDF2, one key operation and three slot trials`() {
        threeVaults()
        for (password in listOf(MAIN, DECOY, WRONG, DURESS)) {
            t.resetCounts()
            val r = unlock(password)
            assertEquals("$password: PBKDF2 calls", 1, t.pbkdf2Calls.get())
            assertEquals("$password: key operations", 1, t.key.finished.get())
            assertEquals("$password: prompts", 1, t.prompt.shown)
            assertEquals("$password: slot trials", 3, t.slotTrials.get())
            if (password == WRONG) assertEquals(UnlockResult.Wrong, r) else assertTrue(r is UnlockResult.Opened)
            lock()
        }
    }

    @Test
    fun `main and decoy passwords open their own vaults`() {
        threeVaults()
        assertEquals("main", nameIn(opened(MAIN)))
        lock()
        assertEquals("decoy", nameIn(opened(DECOY)))
    }

    @Test
    fun `setup asks once per password and numbers the prompts`() {
        setup(MAIN, DECOY, DURESS)
        assertEquals(listOf("1 of 3", "2 of 3", "3 of 3"), t.prompt.subtitles)
        t = TestVault(tmp.newFolder())
        setup(MAIN, DECOY)
        assertEquals(listOf("1 of 2", "2 of 2"), t.prompt.subtitles)
        t = TestVault(tmp.newFolder())
        setup(MAIN)
        assertEquals(listOf<String?>(null), t.prompt.subtitles)
    }

    @Test
    fun `a setup makes one credential key and the counter key, and writes version 3`() {
        setup(MAIN, DECOY, DURESS)
        assertEquals(setOf("permafrost.device.v3.a", "permafrost.counter.v2"), t.key.aliasSet)
        assertEquals(3.toByte(), t.bytes()[4])
    }

    @Test
    fun `setup puts the vaults in random slots`() {
        val positions = (1..12).map {
            t = TestVault(tmp.newFolder())
            setup(MAIN, DECOY)
            t.slotOf(MAIN) to t.slotOf(DECOY)
        }
        assertTrue(positions.all { (m, d) -> m != null && d != null && m != d })
        assertTrue("the main vault is not always in one slot", positions.map { it.first }.toSet().size > 1)
    }

    @Test
    fun `setup refuses passwords that are not all different`() {
        assertEquals(SetupResult.Failed, setup(MAIN, MAIN))
        assertEquals(SetupResult.Failed, setup(MAIN, DECOY, MAIN))
        assertEquals(SetupResult.Failed, setup(MAIN, DECOY, DECOY))
        assertFalse(t.file.exists())
    }

    @Test
    fun `a wrong password counts, a decoy unlock keeps the count, a main unlock clears it`() {
        threeVaults()
        assertEquals(0, t.failures())
        assertEquals(UnlockResult.Wrong, unlock(WRONG))
        assertEquals(UnlockResult.Wrong, unlock(WRONG))
        assertEquals(2, t.failures())
        opened(DECOY)
        lock()
        assertEquals(2, t.failures())
        opened(MAIN)
        lock()
        assertEquals(0, t.failures())
    }

    @Test
    fun `a provider failure on the last allowed guess restores the count and opens nothing`() {
        threeVaults()
        repeat(Vault.MAX_FAILURES - 1) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
        t.onSlotTrial = { throw java.security.ProviderException("unavailable") }
        assertEquals(UnlockResult.Failed, unlock(MAIN))
        assertNull(t.sessions.current())
        assertEquals(Vault.MAX_FAILURES - 1, t.failures())
        t.onSlotTrial = null
        val session = opened(MAIN)
        val before = t.bytes()
        t.onSlotTrial = { throw java.security.ProviderException("unavailable") }
        assertEquals(ChangeResult.Failed, runBlocking { session.changePassword(MAIN, "test-new-pass-1") })
        assertArrayEquals(before, t.bytes())
    }

    @Test
    fun `counter edits cannot reset a guess or trigger a wipe before authentication`() {
        threeVaults()
        assertEquals(UnlockResult.Wrong, unlock(WRONG))
        val original = t.bytes()
        t.resetCounts()
        for (count in listOf(0, Vault.MAX_FAILURES)) {
            val edited = original.copyOf()
            edited[VaultFile.HEADER_SIZE - 1] = count.toByte()
            t.file.writeBytes(edited)
            assertEquals(UnlockResult.Failed, unlock(MAIN))
            assertEquals(0, t.prompt.shown)
            assertArrayEquals(edited, t.bytes())
            assertEquals(DeviceKey.State.PRESENT, t.key.state())
        }
        t.file.writeBytes(original)
        assertEquals("main", nameIn(opened(MAIN)))
    }

    @Test
    fun `a persisted final reservation wipes before any further credential or key operation`() {
        for (count in listOf(Vault.MAX_FAILURES, 255)) {
            t = TestVault(tmp.newFolder())
            threeVaults()
            t.store.write(VaultFile.decode(t.bytes(), t.key)!!.withFailures(count).encode(t.key))
            t.resetCounts()
            assertEquals(UnlockResult.Wiped, unlock(MAIN))
            assertEquals(0, t.prompt.shown)
            assertEquals(0, t.key.begun.get())
            assertEquals(0, t.pbkdf2Calls.get())
            assertEquals(0, t.slotTrials.get())
            assertFalse(t.file.exists())
            assertNull(t.sessions.current())
        }
    }

    @Test
    fun `counter reservation and reset preserve wallet edits made while unlocking`() {
        threeVaults()
        val main = opened(MAIN)
        t.prompt.during = { assertTrue(main.updateMetadata(main.metadata()!!.copy(name = "at prompt"))) }
        assertEquals(UnlockResult.Wrong, unlock(WRONG))
        t.prompt.during = null
        lock()
        val edited = opened(MAIN)
        assertEquals("at prompt", nameIn(edited))
        t.key.onFinish = { assertTrue(edited.updateMetadata(edited.metadata()!!.copy(name = "at finish"))) }
        // Counted and put back as ever, though no session opens over the one open
        assertEquals(UnlockResult.Interrupted, unlock(DECOY))
        t.key.onFinish = null
        lock()
        assertEquals("at finish", nameIn(opened(MAIN)))
    }

    @Test
    fun `the tenth wrong password wipes`() {
        threeVaults()
        repeat(Vault.MAX_FAILURES - 1) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
        assertEquals(Vault.MAX_FAILURES - 1, t.failures())
        assertEquals(UnlockResult.Wiped, unlock(WRONG))
        assertFalse(t.file.exists())
        assertEquals(DeviceKey.State.ABSENT, t.key.state())
        assertTrue(t.appWipes > 0)
        assertEquals(Status.Fresh, t.vault.status())
    }

    @Test
    fun `the guess is on disk before the key operation's result is used`() {
        threeVaults()
        var onDisk = -1
        t.key.onFinish = { onDisk = t.failures() }
        t.key.failFinish = true // the "crash": no result comes back
        unlock(WRONG)
        assertEquals("counted before finish", 1, onDisk)
        t.key.failFinish = false
        t.key.onFinish = null
        // A finish that fails tried no password, so the count is put back
        assertEquals(0, t.failures())
        unlock(WRONG)
        assertEquals(1, t.failures())
    }

    /** From the next write on, every write of the file fails: the temporary file can't be made. */
    private fun blockWrites(): File = File(t.dir, "vault.new").also { it.mkdir(); File(it, "block").writeText("") }

    @Test
    fun `a main or decoy unlock whose count can't be put right opens no session, and says so`() {
        for (password in listOf(MAIN, DECOY)) {
            t = TestVault(tmp.newFolder())
            threeVaults()
            assertEquals(UnlockResult.Wrong, unlock(WRONG))
            var blocker: File? = null
            // After the guess is counted, before its result is used
            t.key.onFinish = { blocker = blockWrites() }
            assertEquals(password, UnlockResult.Failed, unlock(password))
            assertNull(t.sessions.current())
            assertEquals("$password: the guess stays counted, not spent unseen", 2, t.failures())
            t.key.onFinish = null
            blocker!!.deleteRecursively()
            assertTrue(unlock(password) is UnlockResult.Opened)
            lock()
            assertEquals(if (password == MAIN) 0 else 2, t.failures())
        }
    }

    @Test
    fun `a right password at the last allowed guess whose count can't be written says the next unlock wipes`() {
        for (password in listOf(MAIN, DECOY)) {
            t = TestVault(tmp.newFolder())
            threeVaults()
            repeat(Vault.MAX_FAILURES - 1) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
            var blocker: File? = null
            t.key.onFinish = { blocker = blockWrites() }
            assertEquals(password, UnlockResult.NextUnlockWipes, unlock(password))
            assertNull(t.sessions.current())
            assertEquals(password, Vault.MAX_FAILURES, t.failures())
            t.key.onFinish = null
            blocker!!.deleteRecursively()
            assertEquals(password, UnlockResult.Wiped, unlock(password))
        }
    }

    @Test
    fun `a count write that fails once is tried again while the password is known right`() {
        for (password in listOf(MAIN, DECOY)) {
            t = TestVault(tmp.newFolder())
            threeVaults()
            repeat(Vault.MAX_FAILURES - 1) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
            // The first read of the file after the key operation fails, so its write is never made
            var failNext = false
            t.key.onFinish = { failNext = true }
            t.key.onCounterTag = {
                if (failNext) {
                    failNext = false
                    throw java.io.IOException("not answering (test)")
                }
            }
            assertTrue(password, unlock(password) is UnlockResult.Opened)
            lock()
            assertEquals(password, if (password == MAIN) 0 else Vault.MAX_FAILURES - 1, t.failures())
        }
    }

    @Test
    fun `a finish that fails, and whose put-back fails too, leaves the guess counted`() {
        threeVaults()
        var blocker: File? = null
        t.key.onFinish = { blocker = blockWrites() }
        t.key.failFinish = true
        assertEquals(UnlockResult.Failed, unlock(MAIN))
        assertEquals("the safe side", 1, t.failures())
        t.key.onFinish = null
        t.key.failFinish = false
        blocker!!.deleteRecursively()
        opened(MAIN)
        lock()
        assertEquals(0, t.failures())
    }

    @Test
    fun `a last allowed guess that is never checked, and can't be put back, says the next unlock wipes`() {
        val failures = listOf<() -> Unit>(
            { t.key.failFinish = true },
            { t.onSlotTrial = { throw java.security.ProviderException("not answering (test)") } },
        )
        for (fail in failures) for (putBack in listOf(true, false)) {
            t = TestVault(tmp.newFolder())
            threeVaults()
            repeat(Vault.MAX_FAILURES - 1) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
            if (!putBack) t.key.onFinish = { blockWrites() }
            fail()
            assertEquals(if (putBack) UnlockResult.Failed else UnlockResult.NextUnlockWipes, unlock(MAIN))
            assertEquals(if (putBack) Vault.MAX_FAILURES - 1 else Vault.MAX_FAILURES, t.failures())
        }
    }

    @Test
    fun `the guess survives a power cut, the directory synced after the counter's rename and before finish`() {
        threeVaults()
        t.syncedFailures.clear()
        var syncedAtFinish: List<Int?>? = null
        t.key.onFinish = { syncedAtFinish = t.syncedFailures.toList() }
        assertEquals(UnlockResult.Wrong, unlock(WRONG))
        assertEquals("the directory synced with the count of 1 in place", listOf<Int?>(1), syncedAtFinish)
    }

    @Test
    fun `a sync failure after rename keeps setup, wallet edits and password in step with disk`() {
        t.prompt.during = { t.failSync = true }
        val session = (setup() as SetupResult.Done).session
        t.prompt.during = null
        assertTrue(session.saveWallet(wallet("before")))
        assertTrue(session.updateMetadata(session.metadata()!!.copy(name = "after")))
        assertEquals("after", nameIn(session))
        val changed = "test-replacement-1"
        assertEquals(ChangeResult.Changed, runBlocking { session.changePassword(MAIN, changed) })
        assertFalse(session.checkPassword(MAIN))
        assertTrue(session.checkPassword(changed))
        lock()
        t.failSync = false
        assertEquals(UnlockResult.Wrong, unlock(MAIN))
        assertEquals("after", nameIn(opened(changed)))
    }

    @Test
    fun `a failure before rename keeps the previous wallet and password`() {
        threeVaults()
        val session = opened(MAIN)
        val before = t.bytes()
        val block = blockWrites()
        try {
            assertFalse(session.deleteWallet())
            assertEquals(ChangeResult.Failed, runBlocking { session.changePassword(MAIN, "test-replacement-1") })
            assertTrue(session.checkPassword(MAIN))
            assertEquals("main", nameIn(session))
            assertArrayEquals(before, t.bytes())
        } finally {
            block.deleteRecursively()
        }
    }

    @Test
    fun `a visible reservation still checks a password when every directory sync fails`() {
        threeVaults()
        t.resetCounts()
        t.failSync = true
        repeat(Vault.MAX_FAILURES + 2) {
            assertEquals("main", nameIn(opened(MAIN)))
            lock()
            assertEquals(0, t.failures())
        }
        assertEquals(Vault.MAX_FAILURES + 2, t.key.finished.get())
        assertEquals(UnlockResult.Wrong, unlock(WRONG))
        assertEquals(1, t.failures())
        assertEquals("decoy", nameIn(opened(DECOY)))
        lock()
        assertEquals(1, t.failures())
        assertEquals("main", nameIn(opened(MAIN)))
        lock()
        assertEquals(0, t.failures())
        t.failSync = false
    }

    @Test
    fun `a reservation that leaves the file unchanged stops before checking the password`() {
        threeVaults()
        t.resetCounts()
        val before = t.bytes()
        val blocker = blockWrites()
        try {
            assertEquals(UnlockResult.Failed, unlock(MAIN))
            assertEquals(0, t.key.finished.get())
            assertNull(t.sessions.current())
            assertArrayEquals(before, t.bytes())
        } finally {
            blocker.deleteRecursively()
        }
    }

    @Test
    fun `a decoy session may take the main password, which then opens the decoy`() {
        threeVaults()
        val mainSlot = t.slotOf(MAIN)!!
        val mainBytes = t.slotBytes(mainSlot)
        unlock(WRONG)
        val failures = t.failures()

        val decoy = opened(DECOY)
        assertEquals(failures, t.failures())
        val toMain = runBlocking { decoy.changePassword(DECOY, MAIN) }
        assertEquals(ChangeResult.Changed, toMain)
        assertArrayEquals("the main slot is untouched", mainBytes, t.slotBytes(mainSlot))
        assertEquals("and so is the counter", failures, t.failures())

        // One password, two slots: the decoy wins
        lock()
        val both = opened(MAIN)
        assertEquals("decoy", nameIn(both))
        // Changing the decoy password again gives the main vault back
        assertEquals(ChangeResult.Changed, runBlocking { both.changePassword(MAIN, "test-decoy-pass-2") })
        lock()
        assertEquals("main", nameIn(opened(MAIN)))
        lock()
        assertEquals("decoy", nameIn(opened("test-decoy-pass-2")))
    }

    @Test
    fun `a decoy session's change answers the same for the main, the duress and any other password`() {
        threeVaults()
        val answers = listOf(MAIN, DURESS, "test-other-pass-1").map { new ->
            t = TestVault(tmp.newFolder())
            threeVaults()
            runBlocking { opened(DECOY).changePassword(DECOY, new) }
        }
        assertEquals(listOf(ChangeResult.Changed, ChangeResult.Changed, ChangeResult.Changed), answers)
    }

    @Test
    fun `a decoy password changed to the duress password destroys the main vault at the next unlock`() {
        threeVaults()
        assertEquals(ChangeResult.Changed, runBlocking { opened(DECOY).changePassword(DECOY, DURESS) })
        lock()
        // The duress slot wins, and the other two go
        assertEquals("stand-in", nameIn(opened(DURESS)))
        lock()
        assertEquals(UnlockResult.Wrong, unlock(MAIN))
        assertEquals(1, t.standInsMade)
    }

    @Test
    fun `the main password can't become the decoy or duress password`() {
        threeVaults()
        val session = opened(MAIN)
        for (other in listOf(DECOY, DURESS)) {
            val before = t.bytes()
            assertEquals(ChangeResult.Unavailable, runBlocking { session.changePassword(MAIN, other) })
            assertArrayEquals(before, t.bytes())
        }
        lock()
        assertEquals("main", nameIn(opened(MAIN)))
    }

    @Test
    fun `open session confirmations never spend unlock attempts or use the device key`() {
        threeVaults()
        assertEquals(UnlockResult.Wrong, unlock(WRONG))
        val session = opened(DECOY)
        val before = t.bytes()
        t.resetCounts()
        repeat(Vault.MAX_FAILURES) { assertFalse(session.checkPassword(WRONG)) }
        assertTrue(session.checkPassword(DECOY))
        assertEquals(0, t.prompt.shown)
        assertEquals(0, t.key.begun.get())
        assertEquals(1, t.failures())
        assertArrayEquals(before, t.bytes())
        lock()
        assertFalse(session.checkPassword(DECOY))
    }

    @Test
    fun `a change needs the session's own current password and counts nothing`() {
        threeVaults()
        val session = opened(MAIN)
        t.resetCounts()
        assertEquals(ChangeResult.WrongPassword, runBlocking { session.changePassword(DECOY, "test-new-pass-1") })
        assertEquals("no key operation for the old password", 0, t.key.begun.get())
        assertEquals(0, t.failures())
        assertEquals(ChangeResult.Changed, runBlocking { session.changePassword(MAIN, "test-new-pass-1") })
        assertTrue(session.checkPassword("test-new-pass-1"))
        assertFalse(session.checkPassword(MAIN))
        lock()
        assertEquals(UnlockResult.Wrong, unlock(MAIN))
        assertEquals("main", nameIn(opened("test-new-pass-1")))
    }

    @Test
    fun `wrong passwords around decoy unlocks wipe at the tenth wrong one overall`() {
        threeVaults()
        unlock(WRONG)
        unlock(WRONG)
        opened(DECOY)
        lock()
        repeat(Vault.MAX_FAILURES - 3) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
        opened(DECOY)
        lock()
        assertEquals(Vault.MAX_FAILURES - 1, t.failures())
        assertEquals(UnlockResult.Wiped, unlock(WRONG))
    }

    @Test
    fun `after close every write fails and the file is unchanged`() {
        threeVaults()
        val session = opened(MAIN)
        lock()
        val before = t.bytes()
        assertFalse(session.isOpen)
        assertNull(session.metadata())
        assertNull(session.entropy())
        assertFalse(session.saveWallet(wallet("late")))
        assertFalse(session.updateMetadata(wallet("main").metadata.copy(name = "late")))
        assertFalse(session.deleteWallet())
        assertFalse(session.checkPassword(MAIN))
        assertEquals(ChangeResult.WrongPassword, runBlocking { session.changePassword(MAIN, "test-new-pass-1") })
        assertArrayEquals(before, t.bytes())
    }

    @Test
    fun `wallet fixtures have distinct role entropy`() {
        val entropy = listOf("main", "decoy", "stand-in").map { wallet(it).entropy.toList() }
        assertEquals(3, entropy.toSet().size)
    }

    @Test
    fun `a write racing the lock lands whole or not at all`() {
        threeVaults()
        repeat(20) { round ->
            val session = opened(MAIN)
            val name = "round-$round"
            val go = CountDownLatch(1)
            var wrote = false
            val failures = ConcurrentLinkedQueue<Throwable>()
            fun racer(block: () -> Unit) = thread {
                try {
                    go.await()
                    block()
                } catch (e: Throwable) {
                    failures.add(e)
                }
            }
            val writer = racer { wrote = session.updateMetadata(wallet("main").metadata.copy(name = name)) }
            val locker = racer { lock() }
            go.countDown()
            writer.join()
            locker.join()
            failures.peek()?.let { throw it }
            lock()
            val now = nameIn(opened(MAIN))
            // The result matches the file: a write that reports false changed nothing
            assertEquals(if (wrote) name else "main", now)
            assertTrue(t.sessions.current()!!.updateMetadata(wallet("main").metadata))
            lock()
        }
    }

    @Test
    fun `a decoy session writes only its own slot and the header`() {
        threeVaults()
        val decoySlot = t.slotOf(DECOY)!!
        val others = (0 until VaultFile.SLOTS).filter { it != decoySlot }
        val before = others.map { t.slotBytes(it) }
        val decoy = opened(DECOY)
        val initialDecoy = t.slotBytes(decoySlot)
        assertTrue(decoy.updateMetadata(wallet("decoy").metadata.copy(name = "renamed")))
        assertEquals("renamed", nameIn(decoy))
        assertFalse(initialDecoy.contentEquals(t.slotBytes(decoySlot)))

        val renamedDecoy = t.slotBytes(decoySlot)
        assertEquals(ChangeResult.Changed, runBlocking { decoy.changePassword(DECOY, "test-decoy-pass-2") })
        assertTrue(decoy.checkPassword("test-decoy-pass-2"))
        assertFalse(renamedDecoy.contentEquals(t.slotBytes(decoySlot)))

        val rekeyedDecoy = t.slotBytes(decoySlot)
        assertTrue(decoy.deleteWallet())
        assertFalse(decoy.hasWallet())
        assertFalse(rekeyedDecoy.contentEquals(t.slotBytes(decoySlot)))
        others.forEachIndexed { k, i -> assertArrayEquals("slot $i", before[k], t.slotBytes(i)) }
    }

    @Test
    fun `a vault holds one wallet`() {
        setup(MAIN)
        val s = t.sessions.current()!!
        assertTrue(s.saveWallet(wallet("one")))
        assertFalse(s.saveWallet(wallet("two")))
        assertFalse("another wallet's metadata", s.updateMetadata(wallet("two").metadata))
        assertTrue(s.deleteWallet())
        assertFalse(s.hasWallet())
        assertTrue(s.saveWallet(wallet("two")))
    }

    @Test
    fun `a session exposes no role`() {
        val words = listOf("role", "decoy", "duress", "main", "slot", "index")
        val members = VaultSession::class.java.methods.map { it.name } + VaultSession::class.java.fields.map { it.name }
        for (m in members) for (w in words) assertFalse("VaultSession.$m", m.lowercase().contains(w))
        for (method in VaultSession::class.java.methods) {
            assertFalse(method.name, method.returnType.simpleName == "Role")
        }
        val opened = UnlockResult.Opened::class.java.methods.map { it.name }
        assertFalse(opened.any { n -> words.any { n.lowercase().contains(it) } })
    }

    @Test
    fun `a file without its key is lost for good, and nothing is counted`() {
        for (lose in listOf<(FakeDeviceKey) -> Unit>({ it.lose() }, { it.invalidated = true })) {
            t = TestVault(tmp.newFolder())
            threeVaults()
            lose(t.key)
            assertEquals(Status.KeyLost, t.vault.status())
            t.resetCounts()
            assertEquals(UnlockResult.KeyLost, unlock(MAIN))
            assertEquals(0, t.prompt.shown)
            assertEquals(0, t.failures())
        }
    }

    @Test
    fun `a damaged v3 tag with only the retired credential uses lost key recovery`() {
        threeVaults()
        t.file.writeBytes(t.bytes().also { it[it.lastIndex] = (it.last() + 1).toByte() })
        assertEquals(Status.Unsupported(UnsupportedReason.DAMAGED_VAULT), t.vault.status())
        t.key.lose()
        t.key.keys["permafrost.device.v3.b"] = ByteArray(32)
        assertEquals(Status.KeyLost, t.vault.status())
        assertEquals(UnlockResult.KeyLost, unlock(MAIN))
        assertFalse(runBlocking { t.vault.startOverDamaged() })
        assertTrue(t.file.exists())
        assertTrue(runBlocking { t.vault.startOver() })
        assertTrue(t.key.aliasSet.isEmpty())
        assertFalse(t.file.exists())
    }

    @Test
    fun `the Keystore key's own loss, alias present and begin refusing, gives KeyLost at unlock and counts nothing`() {
        threeVaults()
        t.key.invalidatedAtBegin = true
        assertEquals("the alias is still there: the status can't tell", Status.Ready, t.vault.status())
        t.resetCounts()
        for (password in listOf(MAIN, DECOY, DURESS, WRONG)) {
            assertEquals(password, UnlockResult.KeyLost, unlock(password))
        }
        assertEquals("no prompt", 0, t.prompt.shown)
        assertEquals("no key operation", 0, t.key.finished.get())
        assertEquals("nothing counted", 0, t.failures())
        assertTrue("the duress password wiped nothing", t.file.exists())
    }

    @Test
    fun `a key whose state or operation fails for now is a failure that may pass, not a lost key`() {
        threeVaults()
        t.key.failState = true
        assertEquals("the status can't tell, and doesn't claim a loss", Status.Ready, t.vault.status())
        t.resetCounts()
        assertEquals(UnlockResult.Failed, unlock(MAIN))
        assertEquals(0, t.prompt.shown)
        t.key.failState = false
        t.key.failBegin = true
        assertEquals(UnlockResult.Failed, unlock(MAIN))
        assertEquals(0, t.prompt.shown)
        assertEquals(0, t.failures())
        t.key.failBegin = false
        assertEquals("main", nameIn(opened(MAIN)))
    }

    @Test
    fun `the status only reads, and recover deletes nothing while there is a vault`() {
        threeVaults()
        val before = t.bytes()
        assertEquals(Status.Ready, runBlocking { t.vault.recover() })
        assertEquals(0, t.appWipes)
        assertArrayEquals(before, t.bytes())

        // A wipe cut short reads as cleanup needed, and only recover finishes it
        t.key.lose()
        t.failAppWipe = true
        assertFalse(runBlocking { t.vault.startOver() })
        t.failAppWipe = false
        val wipes = t.appWipes
        repeat(2) { assertEquals(Status.Unsupported(UnsupportedReason.CLEANUP_FAILED), t.vault.status()) }
        assertTrue(t.store.wipePending())
        assertEquals("nothing retried", wipes, t.appWipes)
        assertEquals(Status.Fresh, runBlocking { t.vault.recover() })
        assertFalse(t.store.wipePending())

        // A key with no vault file, from a setup cut short: there until recover
        t.key.create()
        assertEquals(Status.Fresh, t.vault.status())
        assertEquals(DeviceKey.State.PRESENT, t.key.state())
        assertEquals(Status.Fresh, runBlocking { t.vault.recover() })
        assertEquals(DeviceKey.State.ABSENT, t.key.state())
    }

    @Test
    fun `recover keeps the key when a lookup of the vault file fails, and says it couldn't check`() {
        t.key.create()
        // A link to itself: every lookup of the file fails, so it is neither seen nor known absent
        Files.createSymbolicLink(t.file.toPath(), t.file.toPath())
        assertFalse(t.store.exists())
        repeat(2) { assertEquals(Status.Unsupported(UnsupportedReason.VAULT_UNCHECKED), runBlocking { t.vault.recover() }) }
        assertEquals(DeviceKey.State.PRESENT, t.key.state())
        assertEquals(0, t.appWipes)

        // Once the file is known to be absent, the key left over goes
        Files.delete(t.file.toPath())
        assertEquals(Status.Fresh, runBlocking { t.vault.recover() })
        assertEquals(DeviceKey.State.ABSENT, t.key.state())
        assertEquals(1, t.appWipes)
    }

    @Test
    fun `a leftover key that can't be cleared keeps the cleanup screen until a later recover clears it`() {
        val cleanup = Status.Unsupported(UnsupportedReason.CLEANUP_FAILED)
        for (part in listOf("key", "app data")) {
            t.key.create() // left over: no file
            t.key.failDelete = part == "key"
            t.failAppWipe = part == "app data"
            assertEquals(part, cleanup, runBlocking { t.vault.recover() })
            repeat(2) { assertEquals("$part: no setup over it", cleanup, t.vault.status()) }

            t.key.failDelete = false
            t.failAppWipe = false
            assertEquals(part, Status.Fresh, runBlocking { t.vault.recover() })
            assertEquals(part, Status.Fresh, t.vault.status())
            assertEquals(part, DeviceKey.State.ABSENT, t.key.state())
        }
    }

    @Test
    fun `a setup that starts while recover clears a leftover key keeps its own key`() {
        t.key.create() // left over: no file
        val loop = TestLoop()
        val scope = Scope(loop)
        var result: SetupResult? = null
        var first = true
        // Without the gate, cleanup could delete the new setup's key.
        t.key.onState = {
            if (first) {
                first = false
                scope.launch { result = t.vault.setUp(MAIN, null, null, t.sessions.generation()) }
                loop.runUntilIdle()
                assertNull(result)
                assertEquals("setup has suspended at the held gate", 0, t.prompt.shown)
            }
        }
        try {
            assertEquals(Status.Fresh, runBlocking { t.vault.recover() })
            loop.runUntil { result != null }
        } finally {
            t.key.onState = null
            scope.cancel()
            loop.runUntil { !scope.job.hasChildren }
        }
        // The cleanup ended with a lock, so the vault is written and no session opens
        assertEquals(SetupResult.Interrupted, result)
        assertEquals(Status.Ready, t.vault.status())
        assertEquals(DeviceKey.State.PRESENT, t.key.state())
        assertNotNull((unlock(MAIN) as? UnlockResult.Opened)?.session)
    }

    @Test
    fun `an unlock while a session is open opens nothing and leaves that session usable`() {
        threeVaults()
        val first = opened(MAIN)
        for (password in listOf(MAIN, DECOY)) assertEquals(UnlockResult.Interrupted, unlock(password))
        assertTrue(first.isOpen && t.sessions.current() === first)
        assertEquals("main", nameIn(first))
        assertTrue(first.checkPassword(MAIN))
        assertTrue(first.deleteWallet())
    }

    @Test
    fun `recover preserves a live session and its key even if the file disappears`() {
        assertTrue(setup() is SetupResult.Done)
        val session = t.sessions.current()!!
        val key = t.key.key!!
        assertTrue(t.file.delete())
        runBlocking { t.vault.recover() }
        assertTrue(session.isOpen && t.sessions.current() === session)
        assertTrue(t.key.key === key)
        assertEquals(0, t.appWipes)

        lock()
        assertEquals(Status.Fresh, runBlocking { t.vault.recover() })
        assertEquals(DeviceKey.State.ABSENT, t.key.state())
        assertEquals(1, t.appWipes)
    }

    @Test
    fun `cleanup failure has a retry state`() {
        threeVaults()
        assertEquals(Status.Ready, t.vault.status())
        t.key.lose()
        t.failAppWipe = true
        assertFalse(runBlocking { t.vault.startOver() })
        assertEquals(Status.Unsupported(UnsupportedReason.CLEANUP_FAILED), t.vault.status())
        t.failAppWipe = false
        assertEquals(Status.Fresh, runBlocking { t.vault.recover() })
    }

    @Test
    fun `a lost counter key routes to damaged vault recovery without guessing`() {
        threeVaults()
        t.key.missingCounter = true
        assertEquals(Status.Unsupported(UnsupportedReason.DAMAGED_VAULT), t.vault.status())
        assertEquals(UnlockResult.Failed, unlock(MAIN))
        t.key.missingCounter = false
        assertEquals(Status.Ready, t.vault.status())
    }

    @Test
    fun `start over fails until both vault files can be deleted`() {
        threeVaults()
        t.key.lose()
        val temp = File(t.dir, "vault.new")
        assertTrue(temp.mkdir())
        val child = File(temp, "child").apply { writeText("test") }
        assertFalse(runBlocking { t.vault.startOver() })
        assertFalse(t.file.exists())
        assertTrue(t.store.wipePending())
        assertEquals(Status.Unsupported(UnsupportedReason.CLEANUP_FAILED), t.vault.status())
        assertTrue(child.delete())
        assertTrue(runBlocking { t.vault.startOver() })
        assertFalse(temp.exists())
        assertFalse(t.store.wipePending())
    }

    @Test
    fun `last miss does not claim a wipe while app cleanup is incomplete`() {
        threeVaults()
        repeat(Vault.MAX_FAILURES - 1) { assertEquals(UnlockResult.Wrong, unlock(WRONG)) }
        t.failAppWipe = true
        assertEquals(UnlockResult.Failed, unlock(WRONG))
        assertTrue(t.store.wipePending())
        t.failAppWipe = false
        assertEquals(Status.Fresh, runBlocking { t.vault.recover() })
        assertFalse(t.store.wipePending())
    }

    @Test
    fun `a wipe deletes the key before the file`() {
        threeVaults()
        t.key.invalidated = true
        var during: Status? = null
        t.key.onDelete = {
            assertTrue(t.file.exists())
            during = t.vault.status()
        }
        assertTrue(runBlocking { t.vault.startOver() })
        assertEquals(Status.Unsupported(UnsupportedReason.CLEANUP_FAILED), during)
        assertFalse(t.file.exists())
        assertTrue(t.appWipes > 0)
    }

    @Test
    fun `a wipe cut short after the key never shows the vault as ready`() {
        threeVaults()
        t.key.delete() // ... and then the process died
        assertEquals(Status.KeyLost, t.vault.status())
        assertTrue("Start over", runBlocking { t.vault.startOver() })
        assertEquals(Status.Fresh, t.vault.status())
    }

    @Test
    fun `Start over wipes when the key is gone, or refuses to start as lost`() {
        for (lose in listOf<(FakeDeviceKey) -> Unit>({ it.lose() }, { it.invalidated = true }, { it.invalidatedAtBegin = true })) {
            t = TestVault(tmp.newFolder())
            threeVaults()
            lose(t.key)
            t.resetCounts()
            assertTrue(runBlocking { t.vault.startOver() })
            assertEquals("no prompt", 0, t.prompt.shown)
            assertFalse(t.file.exists())
            assertEquals(DeviceKey.State.ABSENT, t.key.state())
            assertEquals(Status.Fresh, t.vault.status())
        }
    }

    @Test
    fun `Start over wipes nothing when the key works, or fails for now`() {
        threeVaults()
        val before = t.bytes()
        val aborted = t.key.aborted.get()
        t.resetCounts()
        assertFalse("a working key", runBlocking { t.vault.startOver() })
        assertEquals("its probe was aborted at once", aborted + 1, t.key.aborted.get())
        assertEquals(0, t.key.finished.get())
        t.key.failBegin = true
        assertFalse("an operation that can't start for now", runBlocking { t.vault.startOver() })
        t.key.failBegin = false
        t.key.failState = true
        assertFalse("a state that can't be read for now", runBlocking { t.vault.startOver() })
        t.key.failState = false
        assertEquals(0, t.prompt.shown)
        assertArrayEquals(before, t.bytes())
        assertEquals(Status.Ready, t.vault.status())
        assertEquals("main", nameIn(opened(MAIN)))
    }

    @Test
    fun `a session keeps its slot key until it closes, a duress one as a main one`() {
        threeVaults()
        for (password in listOf(MAIN, DURESS)) {
            lateinit var key: ByteArray
            t.onSlotTrial = { key = it }
            val session = opened(password)
            assertTrue(password, key.any { it != 0.toByte() })
            assertTrue(session.checkPassword(password))
            lock()
            assertTrue(password, key.all { it == 0.toByte() })
        }
    }

    @Test
    fun `setup refuses without StrongBox or a screen lock and leaves nothing`() {
        for ((why, reason) in listOf(
            DeviceKey.Unavailable.NO_STRONGBOX to UnsupportedReason.NO_STRONGBOX,
            DeviceKey.Unavailable.NO_SCREEN_LOCK to UnsupportedReason.NO_SCREEN_LOCK,
        )) {
            t = TestVault(tmp.newFolder())
            t.key.unavailable = why
            assertEquals(Status.Unsupported(reason), t.vault.status())
            assertEquals(SetupResult.Unsupported(reason), setup(MAIN))
            assertFalse(t.file.exists())
            assertEquals(DeviceKey.State.ABSENT, t.key.state())
            assertEquals(0, t.prompt.shown)
        }
    }

    @Test
    fun `setup refuses while a vault exists and changes nothing`() {
        threeVaults()
        assertEquals(Status.Ready, t.vault.status())
        val before = t.bytes()
        val creates = t.key.creates
        t.resetCounts()
        assertEquals(SetupResult.Exists, setup("test-other-pass-1"))
        assertNull(t.sessions.current())
        assertArrayEquals(before, t.bytes())
        assertEquals("no new key", creates, t.key.creates)
        assertEquals(0, t.prompt.shown)
        assertEquals("main", nameIn(opened(MAIN)))
    }

    @Test
    fun `a key the secure element refuses leaves no key and no file`() {
        t.key.refuseCreate = true
        assertEquals(SetupResult.Unsupported(UnsupportedReason.KEY_REFUSED), setup(MAIN, DECOY))
        assertFalse(t.file.exists())
        assertEquals(DeviceKey.State.ABSENT, t.key.state())
    }

    @Test
    fun `a setup cancelled at any prompt leaves no key and no file`() {
        for (at in 0..2) {
            t = TestVault(tmp.newFolder())
            repeat(at) { t.prompt.answers += CredentialPrompt.Result.CONFIRMED }
            t.prompt.answers += CredentialPrompt.Result.CANCELLED
            assertEquals(SetupResult.Cancelled, setup(MAIN, DECOY, DURESS))
            assertFalse(t.file.exists())
            assertEquals(DeviceKey.State.ABSENT, t.key.state())
            assertNull(t.sessions.current())
        }
    }

    @Test
    fun `a cancelled, locked-out or failed prompt counts nothing and opens nothing`() {
        threeVaults()
        for ((answer, expected) in listOf(
            CredentialPrompt.Result.CANCELLED to UnlockResult.Cancelled,
            CredentialPrompt.Result.FAILED to UnlockResult.PromptFailed,
            CredentialPrompt.Result.LOCKED_OUT to UnlockResult.LockedOut,
        )) {
            for (password in listOf(MAIN, WRONG, DURESS)) {
                t.prompt.answers += answer
                val aborted = t.key.aborted.get()
                assertEquals(expected, unlock(password))
                assertEquals(0, t.failures())
                assertNull(t.sessions.current())
                assertTrue(t.file.exists())
                assertEquals(aborted + 1, t.key.aborted.get())
            }
        }
    }

    // Cancellation must wait for PBKDF2 or its output could escape zeroing.
    @Test
    fun `an unlock cancelled at or after its prompt ends only once PBKDF2 has, and leaves no output behind`() {
        for (leg in listOf("at the prompt, PBKDF2 done", "at the prompt, PBKDF2 running", "as the prompt confirms, PBKDF2 running")) {
            t = TestVault(tmp.newFolder())
            threeVaults()
            t.pbkdf2Outputs.clear()
            val aborted = t.key.aborted.get()
            val release = CountDownLatch(1)
            val releaseSoon = { Thread({ Thread.sleep(300); release.countDown() }, "pbkdf2-release").start() }
            val thrown = when (leg) {
                "at the prompt, PBKDF2 done" -> {
                    // Cancelled before PBKDF2 starts, it makes none, and there would be nothing to check
                    t.prompt.during = {
                        val deadline = System.nanoTime() + 10_000_000_000L
                        while (t.pbkdf2Outputs.isEmpty() && System.nanoTime() < deadline) Thread.sleep(1)
                        throw CancellationException("cancelled (test)")
                    }
                    runCatching { unlock(MAIN) }.exceptionOrNull()
                }
                "at the prompt, PBKDF2 running" -> {
                    t.beforePbkdf2 = { release.await(10, TimeUnit.SECONDS) }
                    t.prompt.during = {
                        releaseSoon()
                        throw CancellationException("cancelled (test)")
                    }
                    runCatching { unlock(MAIN) }.exceptionOrNull()
                }
                else -> {
                    t.beforePbkdf2 = { release.await(10, TimeUnit.SECONDS) }
                    var outcome: Result<UnlockResult>? = null
                    lateinit var unlocking: Job
                    t.prompt.during = {
                        unlocking.cancel()
                        releaseSoon()
                    }
                    runBlocking {
                        unlocking = launch { outcome = runCatching { t.vault.unlock(MAIN, t.sessions.generation()) } }
                    }
                    outcome?.exceptionOrNull()
                }
            }
            t.beforePbkdf2 = null
            t.prompt.during = null
            assertTrue("$leg: $thrown", thrown is CancellationException)
            assertEquals("$leg: ended after PBKDF2 had made its output", 1, t.pbkdf2Outputs.size)
            assertTrue("$leg: its PBKDF2 output was zeroed", t.pbkdf2Outputs.single().all { it == 0.toByte() })
            assertEquals("$leg: the operation ended", aborted + 1, t.key.aborted.get())
            assertEquals(leg, 0, t.failures())
            assertEquals("$leg: the gate was let go", "main", nameIn(opened(MAIN)))
        }
    }

    @Test
    fun `whatever setup or an unlock ends in, its PBKDF2 outputs are zeroed`() {
        threeVaults() // three setup prompts and a decoy unlock
        for (password in listOf(MAIN, DECOY, WRONG)) {
            unlock(password)
            lock()
        }
        for (answer in listOf(CredentialPrompt.Result.CANCELLED, CredentialPrompt.Result.FAILED, CredentialPrompt.Result.LOCKED_OUT)) {
            t.prompt.answers += answer
            unlock(MAIN)
        }
        unlock(DURESS)
        lock()
        assertEquals(4 + 3 + 3 + 1, t.pbkdf2Outputs.size)
        t.pbkdf2Outputs.forEachIndexed { i, out -> assertTrue("output $i", out.all { it == 0.toByte() }) }
    }

    @Test
    fun `a lock during the unlock opens nothing, and a main or decoy match still writes the count`() {
        threeVaults()
        unlock(WRONG)
        t.prompt.during = { lock() }
        assertEquals(UnlockResult.Interrupted, unlock(MAIN))
        assertNull(t.sessions.current())
        assertEquals("a main match still clears the count", 0, t.failures())
        unlock(WRONG)
        assertEquals(UnlockResult.Interrupted, unlock(DECOY))
        assertNull(t.sessions.current())
        assertEquals("a decoy match puts it back", 1, t.failures())
        t.prompt.during = null
        assertEquals(Status.Ready, t.vault.status())
    }

    @Test
    fun `a lock during setup writes the vault but opens no session`() {
        var shown = 0
        t.prompt.during = { if (++shown == 2) lock() }
        assertEquals(SetupResult.Interrupted, setup(MAIN, DECOY))
        assertNull(t.sessions.current())
        assertEquals(Status.Ready, t.vault.status())
        opened(DECOY)
    }

    /** The largest record the screens allow: 100 accounts, and a name of 25 characters JSON escapes to 6 bytes each. */
    private fun largestWallet(): StoredWallet {
        val worst = "\u0001".repeat(25)
        return StoredWallet(
            ByteArray(32) { 0xFF.toByte() },
            WalletMetadata(
                id = "i".repeat(36), name = worst, derivationPath = "m/84'/1'/99'", masterFingerprint = "ffffffff",
                hasPassphrase = true, createdAt = Long.MAX_VALUE, accounts = (0..99).toList(), activeAccountNumber = 99,
            )
        )
    }

    @Test
    fun `the largest record the screens allow fits`() {
        val body = VaultCrypto.body(largestWallet()).size
        assertTrue("$body bytes in ${VaultCrypto.MAX_BODY}", body <= VaultCrypto.MAX_BODY)
        setup(MAIN)
        assertTrue(t.sessions.current()!!.saveWallet(largestWallet()))
        lock()
        val session = opened(MAIN)
        assertEquals(largestWallet().metadata, session.metadata())
        assertArrayEquals(largestWallet().entropy, session.entropy())
    }

    @Test
    fun `one byte more than a slot holds is refused and the slot is kept`() {
        setup(MAIN)
        val s = t.sessions.current()!!
        val base = wallet("w")
        assertTrue(s.saveWallet(base))
        fun named(length: Int) = base.metadata.copy(name = "a".repeat(length))
        val emptyName = VaultCrypto.body(StoredWallet(ByteArray(16), named(0))).size
        val fits = VaultCrypto.MAX_BODY - emptyName
        assertEquals(VaultCrypto.MAX_BODY, VaultCrypto.body(StoredWallet(ByteArray(16), named(fits))).size)

        val before = t.bytes()
        assertFalse(s.updateMetadata(named(fits + 1)))
        assertArrayEquals(before, t.bytes())
        assertEquals(base.metadata, s.metadata())
        assertTrue(s.updateMetadata(named(fits)))
        lock()
        assertEquals(fits, opened(MAIN).metadata()!!.name.length)
    }

    @Test
    fun `a slot moved to another position or a file with another salt does not open`() {
        setup(MAIN)
        lock()
        val original = t.bytes()
        val h = VaultFile.HEADER_SIZE
        val n = VaultFile.SLOT_SIZE
        for (from in 0 until VaultFile.SLOTS) {
            // Every position but [from] holds [from]'s slot; [from] holds noise
            val moved = original.copyOf()
            val noise = ByteArray(n).also { java.util.Random(from.toLong()).nextBytes(it) }
            for (to in 0 until VaultFile.SLOTS) {
                val src = if (to == from) noise else original.copyOfRange(h + from * n, h + (from + 1) * n)
                System.arraycopy(src, 0, moved, h + to * n, n)
            }
            t.file.writeBytes(moved)
            assertEquals("slot $from moved", UnlockResult.Wrong, unlock(MAIN))
        }
        val salted = original.copyOf()
        salted[10] = (salted[10] + 1).toByte()
        t.file.writeBytes(salted)
        assertEquals(UnlockResult.Failed, unlock(MAIN))
        t.file.writeBytes(original)
        assertNotNull((unlock(MAIN) as? UnlockResult.Opened)?.session)
    }

    @Test
    fun `a file of another version reads as damaged, whatever key is there, and Start over erases it`() {
        threeVaults()
        val v3 = t.bytes()
        val keys = t.key.aliasSet
        // Cover both tagged and untagged v1 files and the alternate version byte.
        for ((version, bytes) in listOf(1 to v3.copyOf(VaultFile.FILE_SIZE), 1 to v3, 0x83 to v3)) {
            t.file.writeBytes(bytes.copyOf().also { it[4] = version.toByte() })
            assertEquals(Status.Unsupported(UnsupportedReason.DAMAGED_VAULT), t.vault.status())
            t.resetCounts()
            assertEquals(UnlockResult.Failed, unlock(MAIN))
            assertEquals("nothing tried", 0, t.prompt.shown)
            assertFalse("not a lost key", runBlocking { t.vault.startOver() })
            assertTrue(t.file.exists())
            assertEquals(keys, t.key.aliasSet)
        }
        t.key.lose()
        assertEquals(Status.Unsupported(UnsupportedReason.DAMAGED_VAULT), t.vault.status())
        assertTrue(runBlocking { t.vault.startOverDamaged() })
        assertFalse(t.file.exists())
        assertEquals(emptySet<String>(), t.key.aliasSet)
        assertEquals(Status.Fresh, t.vault.status())
    }

    @Test
    fun `a truncated file offers recovery and a repaired file survives stale confirmation`() {
        setup(MAIN)
        lock()
        val original = t.bytes()
        t.file.writeBytes(original.copyOf(VaultFile.FILE_SIZE - 1))
        t.resetCounts()
        assertEquals(UnlockResult.Failed, unlock(MAIN))
        assertEquals("nothing tried", 0, t.prompt.shown)
        assertEquals(Status.Unsupported(UnsupportedReason.DAMAGED_VAULT), t.vault.status())
        assertFalse(runBlocking { t.vault.startOver() })
        t.file.writeBytes(original)
        assertFalse(runBlocking { t.vault.startOverDamaged() })
        assertEquals(Status.Ready, t.vault.status())
        assertNotNull((unlock(MAIN) as? UnlockResult.Opened)?.session)
    }

    @Test
    fun `an authenticated excessive iteration count is rejected before stretching and needs explicit erasure`() {
        threeVaults()
        val bytes = t.bytes()
        java.nio.ByteBuffer.wrap(bytes).putInt(5, Int.MAX_VALUE)
        t.key.counterTag(bytes.copyOf(VaultFile.HEADER_SIZE)).copyInto(bytes, VaultFile.FILE_SIZE)
        t.file.writeBytes(bytes)
        t.resetCounts()
        assertEquals(Status.Unsupported(UnsupportedReason.DAMAGED_VAULT), t.vault.status())
        assertArrayEquals(bytes, t.bytes())
        assertEquals(UnlockResult.Failed, unlock(MAIN))
        assertEquals(0, t.pbkdf2Calls.get())
        assertEquals(0, t.prompt.shown)
        t.key.failState = true
        assertFalse(runBlocking { t.vault.startOverDamaged() })
        assertArrayEquals(bytes, t.bytes())
        t.key.failState = false
        assertTrue(runBlocking { t.vault.startOverDamaged() })
        assertEquals(Status.Fresh, t.vault.status())
    }
}
