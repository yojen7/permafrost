package io.github.yojen7.permafrost.feature.auth

import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.core.storage.VaultFile
import io.github.yojen7.permafrost.storage.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WalletRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val crashes = CrashRule()

    @Test
    fun `closing recovery allows a new unlock after pause`() = runBlocking {
        val t = TestVault(tmp.newFolder())
        t.vault.setUp(MAIN, null, null, t.sessions.generation())
        t.sessions.close()
        damage(t, MAIN)
        val model = AuthViewModel(t.vault, { false }, this) {}
        model.unlockWithPassword(MAIN.toCharArray())
        model.unlockState.first { it.walletDamaged }
        model.requestDamagedWalletDeletion()
        model.closeRecovery()
        assertFalse(model.unlockState.value.walletDamaged)
        assertFalse(model.unlockState.value.confirmDelete)
        assertNull(t.sessions.current())
        model.unlockWithPassword(MAIN.toCharArray())
        model.unlockState.first { it.walletDamaged }
        assertTrue(t.sessions.current()!!.isOpen)
        model.closeRecovery()
    }

    @Test
    fun `closing recovery cancels an outstanding delete before it can update the resumed screen`() {
        val t = TestVault(tmp.newFolder())
        runBlocking { t.vault.setUp(MAIN, null, null, t.sessions.generation()) }
        t.sessions.close()
        damage(t, MAIN)
        val loop = io.github.yojen7.permafrost.core.run.TestLoop(immediate = true)
        val scope = io.github.yojen7.permafrost.core.run.Scope(loop)
        val release = io.github.yojen7.permafrost.core.run.OneShot<Unit>()
        val loads = java.util.concurrent.atomic.AtomicInteger()
        val events = mutableListOf<AuthViewModel.AuthEvent>()
        val model = AuthViewModel(t.vault, {
            if (loads.incrementAndGet() == 1) false else {
                release.await()
                false
            }
        }, scope) { events += it }
        try {
            model.unlockWithPassword(MAIN.toCharArray())
            loop.runUntil { model.unlockState.value.walletDamaged }
            model.requestDamagedWalletDeletion()
            model.deleteDamagedWalletConfirmed()
            loop.runUntil { loads.get() == 2 }
            model.closeRecovery()
            release.complete(Unit)
            loop.runUntil { !scope.job.hasChildren }
            assertEquals(AuthViewModel.UnlockUiState(), model.unlockState.value)
            assertTrue(events.isEmpty())
            assertNull(t.sessions.current())
        } finally {
            release.complete(Unit)
            model.closeRecovery()
            scope.cancel()
            loop.runUntil { !scope.job.hasChildren }
        }
    }

    private fun damage(t: TestVault, password: String): Int {
        val file = VaultFile.decode(t.bytes(), t.key)!!
        val index = t.slotOf(password)!!
        val pre = KeyDerivation.pbkdf2(password.toCharArray(), file.salt, file.iterations)
        val stretched = FakeDeviceKey.hmac(t.key.key!!, pre)
        val key = VaultCrypto.slotKey(stretched)
        try {
            val original = VaultCrypto.open(key, file.aad(index), file.slot(index))!!
            val role = VaultCrypto.parsePayload(original)!!.first
            original.fill(0)
            val damaged = VaultCrypto.payload(role, byteArrayOf(2, 16) + ByteArray(16) + byteArrayOf(123))!!
            try {
                t.store.write(file.withSlot(index, VaultCrypto.seal(key, file.aad(index), damaged)).encode(t.key))
            } finally { damaged.fill(0) }
        } finally {
            pre.fill(0)
            stretched.fill(0)
            key.fill(0)
        }
        return index
    }

    @Test
    fun `a damaged record can be deleted after confirmation without changing other slots`() = runBlocking {
        for (password in listOf(MAIN, DECOY)) {
            val t = TestVault(tmp.newFolder())
            t.vault.setUp(MAIN, DECOY, null, t.sessions.generation())
            t.sessions.close()
            val damagedIndex = damage(t, password)
            val others = (0 until VaultFile.SLOTS).filter { it != damagedIndex }.associateWith(t::slotBytes)
            val events = mutableListOf<AuthViewModel.AuthEvent>()
            val model = AuthViewModel(t.vault, {
                t.sessions.current()?.let { it.metadata() != null || !it.hasWallet() } == true
            }, this) { events += it }
            model.unlockWithPassword(password.toCharArray())
            model.unlockState.first { it.walletDamaged }
            assertTrue(events.isEmpty())
            model.deleteDamagedWalletConfirmed()
            assertFalse(model.unlockState.value.isAuthenticating)
            assertTrue(t.sessions.current()!!.hasWallet())
            model.requestDamagedWalletDeletion()
            model.cancelDamagedWalletDeletion()
            assertFalse(model.unlockState.value.confirmDelete)
            model.requestDamagedWalletDeletion()
            model.deleteDamagedWalletConfirmed()
            model.unlockState.first { !it.isAuthenticating }
            assertFalse(t.sessions.current()!!.hasWallet())
            assertEquals(listOf(AuthViewModel.AuthEvent.UnlockSuccess), events)
            for ((index, bytes) in others) assertArrayEquals(bytes, t.slotBytes(index))
            model.closeRecovery()
            t.sessions.close()
        }
    }

    @Test
    fun `a delete that fails asks for the password again`() = runBlocking {
        val t = TestVault(tmp.newFolder())
        t.vault.setUp(MAIN, null, null, t.sessions.generation())
        t.sessions.close()
        damage(t, MAIN)
        val events = mutableListOf<AuthViewModel.AuthEvent>()
        val model = AuthViewModel(t.vault, { t.sessions.current()?.hasWallet() == false }, this) { events += it }
        model.unlockWithPassword(MAIN.toCharArray())
        model.unlockState.first { it.walletDamaged }
        val file = t.bytes()
        assertTrue(t.file.delete())
        model.requestDamagedWalletDeletion()
        model.deleteDamagedWalletConfirmed()
        model.unlockState.first { !it.walletDamaged }
        assertEquals("Couldn't delete the wallet. Unlock and try again.", model.unlockState.value.errorMessage)
        assertNull(t.sessions.current())
        t.file.writeBytes(file)
        model.unlockWithPassword(MAIN.toCharArray())
        model.unlockState.first { it.walletDamaged }
        model.requestDamagedWalletDeletion()
        model.deleteDamagedWalletConfirmed()
        model.unlockState.first { !it.walletDamaged }
        assertEquals(listOf(AuthViewModel.AuthEvent.UnlockSuccess), events)
        t.sessions.close()
    }

    @Test
    fun `a stale recovery action cannot delete a replacement session record`() = runBlocking {
        val t = TestVault(tmp.newFolder())
        t.vault.setUp(MAIN, null, null, t.sessions.generation())
        t.sessions.close()
        damage(t, MAIN)
        val model = AuthViewModel(t.vault, { false }, this) {}
        model.unlockWithPassword(MAIN.toCharArray())
        model.unlockState.first { it.walletDamaged }
        t.sessions.close()
        val replacement = (t.vault.unlock(MAIN, t.sessions.generation()) as Vault.UnlockResult.Opened).session
        model.requestDamagedWalletDeletion()
        model.deleteDamagedWalletConfirmed()
        model.unlockState.first { !it.isAuthenticating }
        assertTrue(replacement.hasWallet())
        model.closeRecovery()
        assertTrue(replacement.isOpen)
        t.sessions.close()
    }
}
