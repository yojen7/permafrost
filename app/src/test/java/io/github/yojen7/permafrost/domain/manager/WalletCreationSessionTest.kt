package io.github.yojen7.permafrost.domain.manager

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletCreationError
import io.github.yojen7.permafrost.data.model.WalletCreationResult
import io.github.yojen7.permafrost.data.repository.WalletListStore
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.storage.MAIN
import io.github.yojen7.permafrost.storage.TestVault
import io.github.yojen7.permafrost.storage.setUp
import io.github.yojen7.permafrost.storage.unlock
import io.github.yojen7.permafrost.storage.wallet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WalletCreationSessionTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `rejected construction and exceptions erase the working copy only`() {
        val entropy = ByteArray(16) { 7 }
        lateinit var working: ByteArray
        val result = WalletCreationManager.withEntropyCopy(entropy) { copy ->
            working = copy
            WalletCreationManager.buildWallet(
                BitcoinService(), "test", copy, DerivationPaths.forNetwork(false), charArrayOf('\n'), 0
            )
        }
        assertNull(result)
        assertTrue(working.all { it == 0.toByte() })
        val thrown = runCatching {
            WalletCreationManager.withEntropyCopy<Unit>(entropy) {
                working = it
                error("test failure")
            }
        }
        assertTrue(thrown.isFailure)
        assertTrue(working.all { it == 0.toByte() })
        assertTrue(entropy.all { it == 7.toByte() })
    }

    @Test
    fun `createWallet erases its owned entropy when storage throws after construction`() {
        val t = TestVault(tmp.newFolder())
        val original = runBlocking {
            t.vault.setUp(MAIN, null, null, t.sessions.generation())
        } as Vault.SetupResult.Done
        lateinit var working: ByteArray
        val saving = object : VaultSession by original.session {
            override fun saveWallet(wallet: StoredWallet): Boolean {
                working = wallet.entropy
                throw java.io.IOException("test storage refusal")
            }
        }
        val sessions = Sessions()
        sessions.open(saving, sessions.generation())
        val list = WalletListStore()
        val entropy = ByteArray(16) { 7 }
        val result = runBlocking {
            WalletCreationManager(sessions, BitcoinService(), list).createWallet(
                "test", entropy, DerivationPaths.forNetwork(false), CharArray(0), 0
            )
        }
        assertEquals(WalletCreationResult.Error(WalletCreationError.UNKNOWN_ERROR), result)
        assertTrue(working.all { it == 0.toByte() })
        assertTrue(entropy.all { it == 7.toByte() })
        assertTrue(list.current.isEmpty())
        sessions.close()
    }

    @Test
    fun `a close during publication retracts only the new metadata`() {
        val vault = TestVault(tmp.newFolder())
        val original = runBlocking {
            vault.vault.setUp(MAIN, null, null, vault.sessions.generation())
        } as Vault.SetupResult.Done
        val sessions = Sessions()
        val list = WalletListStore()
        val saving = object : VaultSession by original.session {
            override val isOpen: Boolean
                get() {
                    if (list.current.isNotEmpty()) sessions.close()
                    return original.session.isOpen
                }
        }
        sessions.open(saving, sessions.generation())
        val result = runBlocking {
            WalletCreationManager(sessions, BitcoinService(), list).createWallet(
                "test", ByteArray(16), DerivationPaths.forNetwork(false), CharArray(0), 0
            )
        }
        assertEquals(WalletCreationResult.Error(WalletCreationError.LOCKED_AFTER_SAVE), result)
        assertTrue(list.current.isEmpty())
        // Saved all the same, as the error says: the next unlock finds it
        vault.sessions.close()
        val reopened = runBlocking { vault.vault.unlock(MAIN, vault.sessions.generation()) } as Vault.UnlockResult.Opened
        assertTrue(reopened.session.hasWallet())
    }

    @Test
    fun `ending the saving session prevents late publication and preserves its replacement`() {
        for (replace in listOf(false, true)) {
            val vault = TestVault(tmp.newFolder())
            val original = runBlocking {
                vault.vault.setUp(MAIN, null, null, vault.sessions.generation())
            } as Vault.SetupResult.Done
            val sessions = Sessions()
            val list = WalletListStore()
            sessions.onClose(list::clear)
            val other = wallet("replacement").metadata
            val saving = object : VaultSession by original.session {
                // Model a session opened between the end of this one and its close.
                override fun close() {
                    if (!replace) original.session.close()
                }

                override fun saveWallet(wallet: StoredWallet): Boolean {
                    assertTrue(original.session.saveWallet(wallet))
                    if (replace) {
                        sessions.close()
                        assertTrue(sessions.open(original.session, sessions.generation()))
                        list.add(other)
                    } else {
                        sessions.close()
                    }
                    return true
                }
            }
            sessions.open(saving, sessions.generation())
            val creator = WalletCreationManager(sessions, BitcoinService(), list)
            val result = runBlocking {
                creator.createWallet("test", ByteArray(16), DerivationPaths.forNetwork(false), CharArray(0), 0)
            }
            assertEquals(WalletCreationResult.Error(WalletCreationError.LOCKED_AFTER_SAVE), result)
            assertEquals(if (replace) listOf(other) else emptyList(), list.current)
            vault.sessions.close()
        }
    }
}
