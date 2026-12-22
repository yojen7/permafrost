package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.CredentialPrompt
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.core.storage.Vault.SetupResult
import io.github.yojen7.permafrost.core.storage.Vault.UnlockResult
import io.github.yojen7.permafrost.domain.Wallet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The vault takes passwords as `CharArray`s, never as `String`s, and zeroes every array it is
 * given, whatever the outcome; and the array its PBKDF2 read is zeroed too. Each test hands over a
 * fresh array and looks at it after the call.
 */
class VaultPasswordWipeTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var t: TestVault

    @Before
    fun setUp() {
        t = TestVault(tmp.newFolder())
    }

    private fun CharArray.zeroed() = all { it == '\u0000' }

    private fun pw(s: String) = s.toCharArray()

    private fun ready() {
        assertTrue(runBlocking { t.vault.setUp(MAIN, null, null, t.sessions.generation()) } is SetupResult.Done)
        t.sessions.close()
        t.pbkdf2Inputs.clear()
        t.pbkdf2Snapshots.clear()
    }

    private fun unlockWith(password: CharArray): UnlockResult = runBlocking { t.vault.unlock(password, t.sessions.generation()) }

    private fun assertPbkdf2InputsZeroed(vararg expected: String) {
        assertEquals("PBKDF2 read the typed passwords intact", expected.toList(), t.pbkdf2Snapshots.map(::String))
        assertTrue("PBKDF2 was given a password", t.pbkdf2Inputs.isNotEmpty())
        assertTrue("every array PBKDF2 read is zeroed", t.pbkdf2Inputs.all { it.zeroed() })
    }

    @Test
    fun `unlock zeroes the password on every outcome`() {
        ready()
        val cases = listOf<Pair<String, () -> Unit>>(
            "opened" to {},
            "wrong" to {},
            "cancelled" to { t.prompt.answers += CredentialPrompt.Result.CANCELLED },
            "prompt failed" to { t.prompt.answers += CredentialPrompt.Result.FAILED },
            "locked out" to { t.prompt.answers += CredentialPrompt.Result.LOCKED_OUT },
            "device key refuses to begin" to { t.key.failBegin = true },
            "device key refuses to finish" to { t.key.failFinish = true },
        )
        for ((name, arrange) in cases) {
            arrange()
            val typed = pw(if (name == "wrong") WRONG else MAIN)
            val result = unlockWith(typed)
            assertTrue("$name: $result", typed.zeroed())
            t.key.failBegin = false
            t.key.failFinish = false
            t.prompt.answers.clear()
            t.sessions.close()
        }
        // All cases except "device key refuses to begin" invoke PBKDF2
        assertPbkdf2InputsZeroed(MAIN, WRONG, MAIN, MAIN, MAIN, MAIN)
    }

    @Test
    fun `unlock zeroes the password when there is no vault or no key`() {
        val none = pw(MAIN)
        assertEquals(UnlockResult.Interrupted, unlockWith(none))
        assertTrue(none.zeroed())

        ready()
        t.key.lose()
        val lost = pw(MAIN)
        assertEquals(UnlockResult.KeyLost, unlockWith(lost))
        assertTrue(lost.zeroed())
    }

    @Test
    fun `the wiping unlock zeroes the password too`() {
        ready()
        var last: UnlockResult? = null
        repeat(10) {
            val typed = pw("$WRONG-$it")
            last = unlockWith(typed)
            assertTrue(typed.zeroed())
        }
        assertEquals(UnlockResult.Wiped, last)
    }

    @Test
    fun `setup zeroes all three passwords, whatever comes of it`() {
        val a = pw(MAIN)
        val b = pw(DECOY)
        val c = pw(DURESS)
        assertTrue(runBlocking { t.vault.setUp(a, b, c, t.sessions.generation()) } is SetupResult.Done)
        assertTrue(a.zeroed() && b.zeroed() && c.zeroed())
        assertPbkdf2InputsZeroed(MAIN, DECOY, DURESS)

        // A vault is there: nothing is done, and still zeroed
        val again = pw(MAIN)
        assertEquals(SetupResult.Exists, runBlocking { t.vault.setUp(again, null, null, t.sessions.generation()) })
        assertTrue(again.zeroed())
    }

    @Test
    fun `setup zeroes passwords it refuses and when it is cancelled`() {
        val same1 = pw(MAIN)
        val same2 = pw(MAIN)
        assertEquals(SetupResult.Failed, runBlocking { t.vault.setUp(same1, same2, null, t.sessions.generation()) })
        assertTrue(same1.zeroed() && same2.zeroed())

        t.prompt.answers += CredentialPrompt.Result.CANCELLED
        val cancelled = pw(MAIN)
        assertEquals(SetupResult.Cancelled, runBlocking { t.vault.setUp(cancelled, null, null, t.sessions.generation()) })
        assertTrue(cancelled.zeroed())
    }

    @Test
    fun `checkPassword and changePassword zero what they are given`() {
        ready()
        assertTrue(unlockWith(pw(MAIN)) is UnlockResult.Opened)
        val session = t.sessions.current()!!

        val right = pw(MAIN)
        assertTrue(session.checkPassword(right))
        assertTrue(right.zeroed())
        val wrong = pw(WRONG)
        assertFalse(session.checkPassword(wrong))
        assertTrue(wrong.zeroed())

        val badOld = pw(WRONG)
        val unused = pw("test-new-pass-1")
        assertEquals(ChangeResult.WrongPassword, runBlocking { session.changePassword(badOld, unused) })
        assertTrue(badOld.zeroed() && unused.zeroed())

        val old = pw(MAIN)
        val new = pw("test-new-pass-1")
        assertEquals(ChangeResult.Changed, runBlocking { session.changePassword(old, new) })
        assertTrue(old.zeroed() && new.zeroed())
        assertPbkdf2InputsZeroed(MAIN, MAIN, WRONG, WRONG, MAIN, "test-new-pass-1")

        // The new password opens it; a closed session zeroes what it is given too
        t.sessions.close()
        assertTrue(unlockWith(pw("test-new-pass-1")) is UnlockResult.Opened)
        t.sessions.close()
        val late = pw("test-new-pass-1")
        assertFalse(session.checkPassword(late))
        assertTrue(late.zeroed())
    }

    @Test
    fun `the wallet zeroes a password when no session is open`() {
        val wallet = Wallet(t.sessions)
        val typed = pw(MAIN)
        assertFalse(runBlocking { wallet.checkPassword(typed) })
        assertTrue(typed.zeroed())
        val old = pw(MAIN)
        val new = pw(DECOY)
        assertEquals(ChangeResult.Failed, runBlocking { wallet.changePassword(old, new) })
        assertTrue(old.zeroed() && new.zeroed())
    }

    @Test
    fun `setup and change clear every intermediate when tag derivation throws`() {
        for (changing in listOf(false, true)) {
            t = TestVault(tmp.newFolder())
            if (changing) ready()
            val session = if (changing) (unlockWith(pw(MAIN)) as UnlockResult.Opened).session else null
            lateinit var stretched: ByteArray
            lateinit var slot: ByteArray
            t.deriveSlotKey = {
                stretched = it
                VaultCrypto.slotKey(it).also { key -> slot = key }
            }
            // A change first checks the old password, which takes a tag too
            var spare = changing
            t.deriveCheckTag = {
                check(spare) { "test tag failure" }
                spare = false
                VaultCrypto.checkTag(it)
            }
            if (session == null) {
                assertEquals(SetupResult.Failed, runBlocking { t.vault.setUp(MAIN, null, null, t.sessions.generation()) })
                assertFalse(t.file.exists())
            } else {
                assertEquals(ChangeResult.Failed, runBlocking { session.changePassword(MAIN, "test-new-pass-1") })
                t.deriveCheckTag = VaultCrypto::checkTag
                assertTrue(session.checkPassword(MAIN))
            }
            assertTrue(stretched.all { it == 0.toByte() })
            assertTrue(slot.all { it == 0.toByte() })
            assertTrue(t.pbkdf2Outputs.all { pre -> pre.all { it == 0.toByte() } })
        }
    }

    @Test
    fun `a password check that throws clears every intermediate`() {
        ready()
        val session = (unlockWith(pw(MAIN)) as UnlockResult.Opened).session
        t.secrets.clear()
        t.deriveCheckTag = { error("test tag failure") }
        val typed = pw(MAIN)
        assertThrows(IllegalStateException::class.java) { session.checkPassword(typed) }
        assertTrue(typed.zeroed())
        assertEquals(listOf("password tag copy", "password pre"), t.secrets.map { it.first })
        assertTrue(t.secrets.all { (_, bytes) -> bytes.all { it == 0.toByte() } })
    }

    @Test
    fun `NUL cannot alias a credential at setup, unlock, check or change`() {
        val alias = MAIN + '\u0000'
        val bad = pw(alias)
        assertEquals(SetupResult.Failed, runBlocking { t.vault.setUp(pw(MAIN), bad, null, t.sessions.generation()) })
        assertTrue(bad.zeroed())
        assertEquals(0, t.key.creates)
        ready()
        t.resetCounts()
        val typed = pw(alias)
        assertEquals(UnlockResult.Failed, unlockWith(typed))
        assertTrue(typed.zeroed())
        assertEquals(0, t.prompt.shown)
        assertEquals(0, t.failures())
        val session = (unlockWith(pw(MAIN)) as UnlockResult.Opened).session
        assertFalse(session.checkPassword(pw(alias)))
        val replacement = pw(alias)
        assertEquals(ChangeResult.Failed, runBlocking { session.changePassword(pw(MAIN), replacement) })
        assertTrue(replacement.zeroed())
        assertTrue(session.checkPassword(pw(MAIN)))
    }

    @Test
    fun `a password that isn't printable ASCII is refused and zeroed on every vault path, and unlock counts nothing`() {
        val badSetup = pw("bad-\uD83D-pass")
        assertEquals(SetupResult.Failed, runBlocking { t.vault.setUp(badSetup, null, null, t.sessions.generation()) })
        assertTrue(badSetup.zeroed())
        assertFalse(t.file.exists())

        ready()
        val prompts = t.prompt.shown
        // An unpaired surrogate, an accented letter, a typographic apostrophe: no vault has one
        for (bad in listOf("bad-\uD83D-pass", "p\u00e4ssw\u00f6rd-1", "it\u2019s-my-pass")) {
            val badUnlock = pw(bad)
            assertEquals(bad, UnlockResult.Failed, unlockWith(badUnlock))
            assertTrue(badUnlock.zeroed())
        }
        assertEquals("no screen lock prompt", prompts, t.prompt.shown)
        assertEquals("a password no vault can have is no counted guess", 0, t.failures())

        assertTrue(unlockWith(pw(MAIN)) is UnlockResult.Opened)
        val session = t.sessions.current()!!
        for (bad in listOf("bad-\uDD11-pass", "p\u00e4ssw\u00f6rd-1")) {
            val badCheck = pw(bad)
            assertFalse(bad, session.checkPassword(badCheck))
            assertTrue(badCheck.zeroed())
        }

        val okOld = pw(MAIN)
        val badNew = pw("new-\uD83D-pass")
        assertEquals(ChangeResult.Failed, runBlocking { session.changePassword(okOld, badNew) })
        assertTrue(okOld.zeroed() && badNew.zeroed())
    }
}
