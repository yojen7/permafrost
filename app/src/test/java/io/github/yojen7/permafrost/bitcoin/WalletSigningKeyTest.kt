package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.storage.FakeSession
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.data.repository.WalletListStore
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.manager.AccountSwitch
import io.github.yojen7.permafrost.domain.manager.WalletAccountManager
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import io.github.yojen7.permafrost.signer.Network
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.signer.Signed
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.testdata.TestEntropy
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

/**
 * The signing core's door ([Signer]) as the view model uses it, on a wallet opened as the app
 * opens it: the key `Wallet.signingKey` hands out, given to the review and then to the signing,
 * with the bytes `ScanPayloadClassifier` hands on. That takes no Android. On KAT kat-06
 * ([Kat06]) and copies.
 */
class WalletSigningKeyTest {

    private val kat06 = bytes(Kat06.psbt)
    private val kat06Signed = java.util.Base64.getDecoder().decode(KatKit.case("kat-06").signedPsbt!!)

    private fun bytes(psbt: Psbt): ByteArray = Psbt.write(psbt).toByteArray()

    private fun review(psbt: ByteArray, key: WalletKey) = Signer.review(psbt, key) as Review.Readable

    @Test
    fun theBytesTheClassifierHandsOnAreTheBytesScanned() {
        // Wrapped, as a coordinator may show it
        val text = Kat06.write(Kat06.psbt).chunked(76).joinToString("\n")
        assertArrayEquals(kat06, (ScanPayloadClassifier.classifyText(text) as ScannedPayload.Psbt).bytes)
    }

    /** What a review says when the wallet's keys couldn't be asked, and Sign is off. */
    private val notLoaded = SigningRefusal(
        "The wallet isn't loaded, so this transaction couldn't be checked and can't be signed. Open the wallet " +
            "again and scan it once more."
    )

    private val falseClaim =
        "Output #1: The PSBT marks this output as this wallet's, but it doesn't pay this wallet: someone " +
            "may be trying to pass off their address as your change. Don't use this transaction, and " +
            "check the computer that made it."

    /** The testnet wallet of kat-06's mnemonic, as imported. */
    private val stored = WalletCreationManager.buildWallet(
        BitcoinService(), WalletCreationManager.IMPORTED_WALLET_NAME, TestEntropy.of(KatKit.wallet("K1").mnemonic),
        DerivationPaths.forNetwork(testnet = true), passphrase = CharArray(0), accountNumber = 0
    )!!

    /** A session holding [stored]; [closing] runs as it closes, before the wallet's keys are wiped. */
    private class Session(initial: StoredWallet, private val closing: () -> Unit = {}) : FakeSession(initial) {
        val record get() = checkNotNull(stored)
        override fun updateMetadata(metadata: WalletMetadata) = open.also {
            if (it) stored = StoredWallet(record.entropy, metadata)
        }

        override fun close() {
            closing()
            super.close()
        }
    }

    private fun opened(sessions: Sessions = Sessions(), session: VaultSession = Session(stored)): Wallet {
        val wallet = Wallet(sessions)
        assertTrue(sessions.open(session, sessions.generation()))
        assertTrue(runBlocking { wallet.loadWalletList() })
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })
        return wallet
    }

    @Test
    fun theReviewOfAnOpenWallet() {
        val wallet = opened()
        val cases = listOf(
            Triple(Kat06.psbt, listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.Ours(isChange = true, index = 0)), null),
            Triple(Kat06.falseChangeClaim(), listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.ClaimMismatch), falseClaim),
            Triple(
                Kat06.changeAt(1, 57, declared = false),
                listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.Ours(isChange = true, index = 57)),
                null
            ),
            Triple(
                Kat06.changeAt(1, 2_000),
                listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.UntrackedIndex(isChange = true, index = 2_000)),
                "Output #1: This output pays this wallet's change address #2,000. Permafrost shows " +
                    "only the first 2,000 addresses of each branch (#0 to #1,999). Other wallets may not " +
                    "look further, so coins sent here could be missed. In Sparrow, send to an address " +
                    "below #2,000."
            ),
        )
        val key = wallet.signingKey()
        for ((psbt, rows, refusal) in cases) {
            val review = review(bytes(psbt), key)
            assertEquals(2, review.details.outputs.size)
            assertTrue(review.details.outputs.all { it.address.startsWith("tb1") })
            assertEquals(rows, review.outputs)
            assertEquals(refusal, review.refusal?.message)
        }
    }

    private val keysUnavailable = Signed.Refused(notLoaded)

    private fun assertSigned(result: Signed) {
        assertTrue("$result", result is Signed.Ok)
        assertArrayEquals(kat06Signed, (result as Signed.Ok).psbt)
    }

    @Test
    fun theKeyThatReviewedSignsWhileItsWalletIsOpen() {
        val wallet = opened()
        val key = wallet.signingKey()
        assertTrue(key.isOpen)
        assertNull(review(kat06, key).refusal)
        assertSigned(Signer.sign(kat06, key))
    }

    @Test
    fun aSessionEndBetweenReviewAndSignRefusesEvenOnceTheWalletIsOpenAgain() {
        val wallet = opened()
        val reviewed = wallet.signingKey()
        assertNull(review(kat06, reviewed).refusal)

        // Leaving the wallet wipes its keys; it is then opened again, as the same wallet
        wallet.unload(keepList = true)
        assertFalse(reviewed.isOpen)
        assertEquals(keysUnavailable, Signer.sign(kat06, reviewed))
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })
        assertFalse(reviewed.isOpen)
        assertEquals(keysUnavailable, Signer.sign(kat06, reviewed))

        // A review made now signs
        val again = wallet.signingKey()
        assertNull(review(kat06, again).refusal)
        assertSigned(Signer.sign(kat06, again))
    }

    @Test
    fun aSessionThatEndsSignsNothingEvenBeforeItsWalletIsWiped() {
        // Its close can wait for a write in progress, and the wallet's keys are wiped only after it
        for (end in listOf<(Sessions) -> Unit>({ it.close() }, { it.open(Session(stored), it.generation()) })) {
            val sessions = Sessions()
            lateinit var wallet: Wallet
            lateinit var key: WalletKey
            var during: Pair<Review.Readable, Signed>? = null
            wallet = opened(sessions, Session(stored) {
                assertTrue(wallet.getActiveWalletState()!!.key().isOpen)
                during = review(kat06, key) to Signer.sign(kat06, key)
            })
            key = wallet.signingKey()
            assertNull(review(kat06, key).refusal)

            end(sessions)
            val (unchecked, signed) = during!!
            assertEquals(notLoaded, unchecked.refusal)
            assertEquals(listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.External), unchecked.outputs)
            assertEquals(keysUnavailable, signed)
            assertFalse(key.isOpen)
        }
    }

    @Test
    fun anotherWalletMadeActiveAndThenThisOneAgainClosesTheKey() {
        val other = WalletCreationManager.buildWallet(
            BitcoinService(), "other", TestEntropy.of(TestEntropy.ABANDON_ABOUT),
            DerivationPaths.forNetwork(testnet = true), passphrase = CharArray(0), accountNumber = 0
        )!!
        val session = Session(stored)
        val wallet = opened(session = session)
        val reviewed = wallet.signingKey()
        assertNull(review(kat06, reviewed).refusal)

        // In the same session, with nothing wiped by the switch
        session.stored = other
        assertTrue(runBlocking { wallet.openWallet(other.metadata.id) })
        assertFalse(reviewed.isOpen)
        session.stored = stored
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })
        assertFalse(reviewed.isOpen)
        assertEquals(keysUnavailable, Signer.sign(kat06, reviewed))

        assertSigned(Signer.sign(kat06, wallet.signingKey()))
    }

    @Test
    fun aSwitchSavesTheNewAccountOnlyOnceItHasLoaded() {
        val session = Session(StoredWallet(stored.entropy, stored.metadata.copy(accounts = listOf(0, 1))))
        val sessions = Sessions().also { assertTrue(it.open(session, it.generation())) }
        val list = WalletListStore().apply { add(session.record.metadata) }
        val id = stored.metadata.id
        val manager = WalletAccountManager(sessions, list)
        // Each open's account, and the account the vault names meanwhile
        val opened = mutableListOf<Pair<Int, Int>>()

        // Cut short while the new account loads (Back, say): nothing was saved
        assertThrows(CancellationException::class.java) {
            runBlocking {
                manager.switchAccount(id, 1, onUnloadWallet = {}) { account ->
                    opened += account to session.record.metadata.activeAccountNumber
                    throw CancellationException("left the screen")
                }
            }
        }
        assertEquals(listOf(1 to 0), opened)
        assertEquals(0, session.record.metadata.activeAccountNumber)
        assertEquals(0, list.find(id)!!.activeAccountNumber)

        // Loaded, then saved, with an account added during the load kept
        opened.clear()
        val switched = runBlocking {
            manager.switchAccount(id, 1, onUnloadWallet = {}) { account ->
                opened += account to session.record.metadata.activeAccountNumber
                assertTrue(manager.addAccount(id, 2))
                true
            }
        }
        assertEquals(AccountSwitch.SWITCHED, switched)
        assertEquals(listOf(1 to 0), opened)
        assertEquals(1, session.record.metadata.activeAccountNumber)
        assertEquals(listOf(0, 1, 2), session.record.metadata.accounts)
        assertEquals(session.record.metadata, list.find(id))
    }

    @Test
    fun anAccountThatDoesNotLoadOrIsNotSavedIsNotLeftInUse() {
        for (loads in listOf(false, true)) {
            val session = Session(StoredWallet(stored.entropy, stored.metadata.copy(accounts = listOf(0, 1))))
            val sessions = Sessions().also { assertTrue(it.open(session, it.generation())) }
            // A session that has ended takes no write: the new account loads but isn't saved
            if (loads) session.close()
            val list = WalletListStore().apply { add(session.record.metadata) }
            val id = stored.metadata.id
            val events = mutableListOf<String>()
            var opens = 0

            val switched = runBlocking {
                WalletAccountManager(sessions, list).switchAccount(id, 1, onUnloadWallet = { events += "unload" }) { account ->
                    events += "open $account, vault ${session.record.metadata.activeAccountNumber}"
                    loads || ++opens > 1
                }
            }

            assertEquals("$loads", AccountSwitch.UNCHANGED, switched)
            // Unloaded again before the old account opens: a loaded wallet would open as it is
            assertEquals("$loads", listOf("unload", "open 1, vault 0", "unload", "open 0, vault 0"), events)
            assertEquals(0, session.record.metadata.activeAccountNumber)
            assertEquals(0, list.find(id)!!.activeAccountNumber)
        }
    }

    @Test
    fun aSwitchThatCannotPutTheOldAccountBackSaysNothingIsOpen() {
        val id = stored.metadata.id
        fun switch(session: Session, onOpenWallet: () -> Boolean): AccountSwitch {
            val sessions = Sessions().also { assertTrue(it.open(session, it.generation())) }
            val list = WalletListStore().apply { add(session.record.metadata) }
            return runBlocking {
                WalletAccountManager(sessions, list).switchAccount(id, 1, onUnloadWallet = {}) { onOpenWallet() }
            }
        }
        fun session() = Session(StoredWallet(stored.entropy, stored.metadata.copy(accounts = listOf(0, 1))))

        // The session ended while the new account was loading
        val ended = session()
        assertEquals(AccountSwitch.NOTHING_OPEN, switch(ended) { ended.close(); false })

        // Neither account loads, and the vault still names the old one
        val unloadable = session()
        assertEquals(AccountSwitch.NOTHING_OPEN, switch(unloadable) { false })
        assertEquals(0, unloadable.record.metadata.activeAccountNumber)
    }

    @Test
    fun anAccountSwitchedAwayAndBackClosesTheKey() {
        val wallet = opened(session = Session(StoredWallet(stored.entropy, stored.metadata.copy(accounts = listOf(0, 1)))))
        val id = stored.metadata.id
        val reviewed = wallet.signingKey()
        assertNull(review(kat06, reviewed).refusal)

        assertEquals(AccountSwitch.SWITCHED, runBlocking { wallet.switchActiveAccount(id, 1) })
        assertEquals(KeyPath("m/84'/1'/1'"), wallet.signingKey().accountPath)
        assertEquals(AccountSwitch.SWITCHED, runBlocking { wallet.switchActiveAccount(id, 0) })
        assertFalse(reviewed.isOpen)
        assertEquals(keysUnavailable, Signer.sign(kat06, reviewed))

        assertSigned(Signer.sign(kat06, wallet.signingKey()))
    }

    @Test
    fun aWalletsKeyHasItsWalletsNetworkAndAccount() {
        // The signer takes both from the key alone; the other tests make their keys without a WalletState
        val paths = listOf("m/84'/0'/0'", "m/84'/0'/1'", "m/84'/1'/0'", "m/84'/1'/7'")
        val networks = listOf(Network.MAINNET, Network.MAINNET, Network.TESTNET, Network.TESTNET)
        val keys = paths.map { WalletState("w", it, "00000000", master = null, accountPublicKey = null).key() }
        assertEquals(networks.zip(paths.map(::KeyPath)), keys.map { it.network to it.accountPath })
    }

    @Test
    fun aWalletWipedBeforeTheReviewLeavesItUncheckedAndSaysSo() {
        val wallet = opened()
        val key = wallet.signingKey()
        // What a session end does to the state, before the wallet forgets it
        wallet.getActiveWalletState()!!.wipe()
        val unchecked = review(kat06, key)
        assertEquals(listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.External), unchecked.outputs)
        assertEquals(notLoaded, unchecked.refusal)
        // Whatever the PSBT is: one the gate refuses by itself is not blamed either
        assertEquals(notLoaded, review(bytes(Kat06.falseChangeClaim()), key).refusal)
        // And nothing is signed
        assertEquals(keysUnavailable, Signer.sign(kat06, key))
    }

    @Test
    fun unreadableBytesAreNoReviewAndNoSignature() {
        val wallet = opened()
        val damaged = kat06.copyOf(kat06.size - 6)
        val key = wallet.signingKey()
        assertEquals(Review.Unreadable(SigningRefusal(Signer.CANNOT_REVIEW)), Signer.review(damaged, key))
        val unreadable = "This transaction couldn't be checked, so no signed transaction was released. Export it from Sparrow again and scan it once more."
        assertEquals(Signed.Refused(SigningRefusal(unreadable)), Signer.sign(damaged, key))
    }

    @Test
    fun withoutAnOpenWalletNoOutputIsTheWalletsAndNothingIsSigned() {
        val key = Wallet(Sessions()).signingKey()
        assertFalse(key.isOpen)
        val unchecked = review(kat06, key)
        assertEquals(listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.External), unchecked.outputs)
        assertEquals(notLoaded, unchecked.refusal)
        assertEquals(keysUnavailable, Signer.sign(kat06, key))
    }
}
