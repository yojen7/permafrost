package io.github.yojen7.permafrost.feature.wallet.details

import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.btc.Bitcoin
import io.github.yojen7.permafrost.btc.decodeExtendedPublicKey
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.data.model.BitcoinAddress
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.manager.AccountSwitch
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.signer.SINGLE_SIG_ADDRESS_GAP
import io.github.yojen7.permafrost.signer.chainHash
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen
import io.github.yojen7.permafrost.storage.FakeSession
import io.github.yojen7.permafrost.testdata.TestEntropy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wallet screens on the stack (Wallet details and the five it opens), and what they decide
 * themselves: the fingerprint shown, where the address list ends, the address to compare on Export,
 * which account can be removed, which account number can be added. What they draw is checked on the emulator.
 */
class WalletScreensTest {

    private val wallet = Wallet(Sessions())
    private val dialogs = DialogRegistry()
    private val address = BitcoinAddress("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", 0, false)

    /** The six screens as AppScreens makes them, by the route each sits under. */
    private fun screens(): Map<Route, Screen> = listOf(
        WalletDetailsScreen(wallet, dialogs, onOpen = {}, onClose = {}, onLock = {}),
        PaperBackupScreen(wallet, dialogs, onBack = {}),
        AddressesScreen(wallet, onBack = {}, onAddress = {}),
        AddressDetailScreen(wallet, address, "m/84'/0'/0'", onBack = {}),
        ExportScreen(wallet, onBack = {}),
        AccountsScreen(wallet, dialogs, onBack = {}, onLock = {}),
    ).associateBy { it.route }

    // ==================== The stack ====================

    @Test
    fun `each wallet screen has its own route, and each needs a session`() {
        assertEquals(
            setOf(Route.WALLET_DETAILS, Route.BACKUP_CHECK, Route.ADDRESSES, Route.ADDRESS_DETAIL, Route.DESCRIPTORS, Route.DIFFERENT_ACCOUNTS),
            screens().keys
        )
        for (route in screens().keys) assertFalse("$route", route.opensSession)
    }

    // ==================== Wallet details: the fingerprint ====================

    @Test
    fun `the fingerprint shown is the stored one, as a record whose seed gives another never opens`() {
        val stored = WalletCreationManager.buildWallet(
            BitcoinService(), WalletCreationManager.IMPORTED_WALLET_NAME, TestEntropy.of(TestEntropy.ABANDON_ABOUT),
            DerivationPaths.forNetwork(testnet = false), passphrase = CharArray(0), highestAccount = 0
        )!!
        for (fingerprint in listOf(stored.metadata.masterFingerprint, "00000000")) {
            val sessions = Sessions()
            val wallet = Wallet(sessions)
            val record = StoredWallet(stored.entropy.copyOf(), stored.metadata.copy(masterFingerprint = fingerprint))
            assertTrue(sessions.open(FakeSession(record), sessions.generation()))
            val opened = runBlocking { wallet.openWallet(record.metadata.id) }
            assertEquals(fingerprint, fingerprint == stored.metadata.masterFingerprint, opened)
            if (opened) assertEquals(fingerprint, wallet.getMasterFingerprint())
            else assertNull(wallet.getActiveWalletState())
        }
    }

    // ==================== Addresses: where the list ends ====================

    @Test
    fun `the address list grows by twenty and ends at the index the review refuses`() {
        assertEquals(20, nextAddressCount(0))
        assertEquals(20, nextAddressCount(20))
        assertEquals(20, nextAddressCount(1_980))
        // A list that is not a whole number of batches still ends on the bound
        assertEquals(7, nextAddressCount(1_993))
        assertEquals(0, nextAddressCount(2_000))
        assertEquals(0, nextAddressCount(2_020))
        // The last address shown is #1999: the review refuses an output of the wallet's from #2000 on
        var loaded = 0
        while (nextAddressCount(loaded) > 0) loaded += nextAddressCount(loaded)
        assertEquals(2_000, loaded)
        assertEquals(SINGLE_SIG_ADDRESS_GAP, loaded)
    }

    // ==================== Export ====================

    /** The test mnemonic's wallet with accounts 0 to 3, open on account 0, in a vault that takes changes. */
    private class OpenWallet(testnet: Boolean) {
        val session = object : FakeSession(
            WalletCreationManager.buildWallet(
                BitcoinService(), WalletCreationManager.IMPORTED_WALLET_NAME, TestEntropy.of(TestEntropy.ABANDON_ABOUT),
                DerivationPaths.forNetwork(testnet), passphrase = CharArray(0), highestAccount = 3
            )
        ) {
            override fun updateMetadata(metadata: WalletMetadata) = open.also {
                if (it) stored = StoredWallet(stored!!.entropy, metadata)
            }
        }
        val id = session.metadata()!!.id
        val wallet: Wallet

        init {
            val sessions = Sessions()
            wallet = Wallet(sessions)
            assertTrue(sessions.open(session, sessions.generation()))
            assertTrue(runBlocking { wallet.loadWalletList() && wallet.openWallet(id) })
        }

        fun switchTo(account: Int) =
            assertEquals(AccountSwitch.SWITCHED, runBlocking { wallet.switchActiveAccount(id, account) })
    }

    @Test
    fun `the address on Export is the first that Addresses lists, and the first of the exported key`() {
        for (testnet in listOf(false, true)) {
            val open = OpenWallet(testnet)
            val wallet = open.wallet
            val shown = listOf(0, 3).map { account ->
                open.switchTo(account)
                val address = firstReceiveAddress(wallet, wallet.getActiveWalletState()!!)!!
                assertEquals(wallet.generateAddresses(ADDRESS_BATCH, offset = 0, isChange = false)!![0].address, address)

                val descriptor = wallet.getExportDescriptor()!!
                assertTrue(descriptor, descriptor.startsWith("wpkh([73c5da0a/84h/${if (testnet) 1 else 0}h/${account}h]"))
                val exported = decodeExtendedPublicKey(descriptor.substringAfter(']').substringBefore('/')).second
                val first = exported.derivePublicKey(0).derivePublicKey(0).publicKey
                assertEquals(Bitcoin.computeP2WpkhAddress(first, chainHash(testnet)), address)
                address
            }
            // Account 0's, as other software has it; account 3's is another
            val known = KatKit.wallet("K1").run { if (testnet) this.testnet else mainnet }.addresses.getValue("receive0")
            assertEquals(known.address, shown[0])
            assertNotEquals(shown[0], shown[1])
        }
    }

    @Test
    fun `an address that comes once another account is open, or none, is not shown`() {
        val open = OpenWallet(testnet = true)
        val before = open.wallet.getActiveWalletState()!!
        open.switchTo(1)
        assertNull(firstReceiveAddress(open.wallet, before))
        val after = open.wallet.getActiveWalletState()!!
        assertNotNull(firstReceiveAddress(open.wallet, after))
        open.wallet.lock()
        assertNull(firstReceiveAddress(open.wallet, after))
    }

    // ==================== Accounts ====================

    private fun metadata(accounts: List<Int>, active: Int) = WalletMetadata(
        id = "w", name = "Wallet", derivationPath = "m/84'/0'/$active'", masterFingerprint = "73c5da0a",
        hasPassphrase = false, createdAt = 1, accounts = accounts, activeAccountNumber = active
    )

    @Test
    fun `an account can be removed unless it is in use or the last one`() {
        val two = metadata(listOf(0, 1), active = 0)
        assertFalse(canRemoveAccount(two, 0))
        assertTrue(canRemoveAccount(two, 1))
        assertFalse(canRemoveAccount(two, 2))
        assertFalse(canRemoveAccount(metadata(listOf(3), active = 3), 3))
        val three = metadata(listOf(0, 1, 7), active = 7)
        assertEquals(listOf(0, 1), three.accounts.filter { canRemoveAccount(three, it) })
    }

    @Test
    fun `removing takes an account off the open wallet, never the one in use or the last one`() {
        val open = OpenWallet(testnet = true)
        val stored = { open.session.metadata()!!.accounts }
        fun remove(number: Int) = runBlocking { open.wallet.removeAccountFromWallet(open.id, number) }

        open.switchTo(1)
        assertFalse(remove(1))
        assertFalse(remove(7))
        assertEquals(listOf(0, 1, 2, 3), stored())
        assertTrue(remove(3))
        // A second tap on the same question
        assertFalse(remove(3))
        assertEquals(listOf(0, 1, 2), stored())
        assertEquals(listOf(0, 1, 2), open.wallet.wallets.value.single().accounts)
        assertTrue(remove(0) && remove(2))
        assertFalse(remove(1))
        assertEquals(listOf(1), stored())
    }

    @Test
    fun `nothing is removed once the vault is locked`() {
        val open = OpenWallet(testnet = true)
        val session = open.session
        open.wallet.lock()
        assertFalse(runBlocking { open.wallet.removeAccountFromWallet(open.id, 3) })
        assertEquals(listOf(0, 1, 2, 3), session.stored!!.metadata.accounts)
    }

    @Test
    fun `an account number to add is 0 to 99 and not one the wallet has`() {
        val existing = listOf(0, 5)
        assertEquals(1, nextAccountNumber(existing))
        assertEquals(null, nextAccountNumber((0..99).toList()))
        assertEquals(AccountNumberAnswer.Add(1), accountNumberAnswer("1", existing))
        assertEquals(AccountNumberAnswer.Add(99), accountNumberAnswer("99", existing))
        assertEquals(AccountNumberAnswer.Add(7), accountNumberAnswer("07", existing))
        assertEquals(AccountNumberAnswer.Exists(0), accountNumberAnswer("0", existing))
        assertEquals(AccountNumberAnswer.Exists(5), accountNumberAnswer("05", existing))
        for (typed in listOf("", " ", "100", "-1", "1.5", "1 ", "x", "99999999999999999999", "١")) {
            assertEquals("\"$typed\"", AccountNumberAnswer.OutOfRange, accountNumberAnswer(typed, existing))
        }
    }
}
