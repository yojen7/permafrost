package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.testdata.TestEntropy
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.PsbtUtils
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.domain.signingKeyOf
import io.github.yojen7.permafrost.signer.internal.WalletSigningService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A PSBT's text reaches the review and the signer as `ScanPayloadClassifier` hands it on: the
 * scanned bytes, encoded again as canonical base64. `PsbtUtils.parsePsbt` reads it as strictly as
 * the classifier read the scan. That takes no Android, so the review's entry points are called
 * here as the view model calls them, on a wallet opened as the app opens it:
 * `Wallet.classifyPsbtOutputs` beside `Wallet.signingRefusal`. On KAT kat-06 ([Kat06]) and copies.
 */
class PsbtBase64Test {

    private val kat06 = Kat06.write(Kat06.psbt)

    private fun written(psbt: Psbt?) = psbt?.let { Psbt.write(it) }

    @Test
    fun theTextTheClassifierHandsOnIsRead() {
        // Wrapped, as a coordinator may show it: the classifier hands on the bytes as canonical base64
        val handedOn = (ScanPayloadClassifier.classifyText(kat06.chunked(76).joinToString("\n")) as ScannedPayload.Psbt).base64
        assertEquals(kat06, handedOn)
        assertEquals(written(Kat06.psbt), written(PsbtUtils.parsePsbt(handedOn)))
    }

    @Test
    fun anythingOutsideTheBase64AlphabetIsUnreadable() {
        val cases = listOf(
            "a line break" to kat06.chunked(76).joinToString("\n"),
            "a space" to kat06.substring(0, 40) + " " + kat06.substring(40),
            "a character outside base64" to kat06.substring(0, 40) + "*" + kat06.substring(40),
            "a no-break space in front" to " " + kat06,
            "padding in the middle" to kat06.substring(0, 40) + "=" + kat06.substring(40),
        )
        for ((label, text) in cases) {
            assertNotEquals(label, kat06, text)
            assertNull(label, PsbtUtils.parsePsbt(text))
        }
        val urlSafe = kat06.replace('+', '-').replace('/', '_')
        if (urlSafe != kat06) assertNull("URL-safe base64", PsbtUtils.parsePsbt(urlSafe))
    }

    // ==================== The review's entry points, on an open wallet ====================

    private val falseClaim =
        "Output #1: The PSBT marks this output as this wallet's, but it doesn't pay this wallet. " +
            "Permafrost won't sign a transaction that passes off another address as the wallet's own."

    /** The testnet wallet of kat-06's mnemonic, as imported. */
    private val stored = WalletCreationManager.buildWallet(
        BitcoinService(), WalletCreationManager.IMPORTED_WALLET_NAME, TestEntropy.of(KatKit.wallet("K1").mnemonic),
        DerivationPaths.forNetwork(testnet = true), passphrase = CharArray(0), accountNumber = 0
    )!!

    /** A session holding [stored]. */
    private class Session(private val stored: StoredWallet) : VaultSession {
        @Volatile
        private var open = true
        override val isOpen get() = open
        override fun metadata(): WalletMetadata? = if (open) stored.metadata else null
        override fun entropy(): ByteArray? = if (open) stored.entropy.copyOf() else null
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

    private fun opened(): Wallet {
        val sessions = Sessions()
        val wallet = Wallet(sessions)
        assertTrue(sessions.open(Session(stored), sessions.generation()))
        assertTrue(runBlocking { wallet.loadWalletList() })
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id, showLoading = false) })
        return wallet
    }

    @Test
    fun theReviewAndTheGateOfAnOpenWallet() {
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
                "Output #1: This output pays this wallet's change address #2000. Permafrost shows and checks only the " +
                    "first 2000 addresses of each branch (#0 to #1999), and your wallets may never look this " +
                    "far for these coins, so it refused."
            ),
        )
        val key = wallet.signingKey()
        for ((psbt, rows, refusal) in cases) {
            val text = Kat06.write(psbt)
            assertEquals(2, wallet.getPsbtDetails(text, key)?.outputs?.size)
            assertEquals(rows, wallet.classifyPsbtOutputs(text, key))
            assertEquals(refusal, wallet.signingRefusal(text, key)?.message)
        }
    }

    // ==================== M5: the key that reviewed is the key that signs ====================

    private val keysUnavailable = "Failed to access wallet keys. Try reloading the wallet."

    @Test
    fun theKeyThatReviewedSignsWhileItsWalletIsOpen() {
        val wallet = opened()
        val key = wallet.signingKey()
        assertTrue(key.isOpen)
        assertNull(wallet.signingRefusal(kat06, key))
        assertEquals(Wallet.PsbtSigningResult.Success(KatKit.case("kat-06").signedPsbt!!), wallet.signPsbt(kat06, key))
    }

    @Test
    fun aSessionEndBetweenReviewAndSignRefusesEvenOnceTheWalletIsOpenAgain() {
        val wallet = opened()
        val reviewed = wallet.signingKey()
        assertNull(wallet.signingRefusal(kat06, reviewed))

        // Leaving the wallet wipes its keys; it is then opened again, as the same wallet
        wallet.unloadAllWalletKeys()
        assertFalse(reviewed.isOpen)
        assertEquals(keysUnavailable, (wallet.signPsbt(kat06, reviewed) as Wallet.PsbtSigningResult.Failure).message)
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id, showLoading = false) })
        assertFalse(reviewed.isOpen)
        val refused = wallet.signPsbt(kat06, reviewed) as Wallet.PsbtSigningResult.Failure
        assertEquals(keysUnavailable, refused.message)
        assertTrue(refused.refusals.isEmpty())

        // A review made now signs
        val again = wallet.signingKey()
        assertNull(wallet.signingRefusal(kat06, again))
        assertTrue(wallet.signPsbt(kat06, again) is Wallet.PsbtSigningResult.Success)
    }

    @Test
    fun anotherWalletInItsPlaceClosesTheKeyThoughNothingWasWiped() {
        fun state(): WalletState {
            val keys = BitcoinService().walletFromSeed(io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(KatKit.wallet("K1").mnemonic.split(" "), ""), "m/84'/1'/0'")!!
            return WalletState("w", "m/84'/1'/0'", keys.fingerprint, keys.master, keys.accountPublicKey)
        }
        val reviewedBy = state()
        val other = state()
        var active: WalletState? = reviewedBy
        val key = signingKeyOf(reviewedBy, { active })
        assertTrue(key.isOpen)
        assertNull(WalletSigningService().signingRefusal(kat06, key))

        // The same seed and account, even: it is not the wallet the review asked
        active = other
        assertFalse(reviewedBy.isWiped())
        assertFalse(key.isOpen)
        val refused = WalletSigningService().signSingleSig(kat06, key) as WalletSigningService.SigningResult.Failure
        assertEquals(keysUnavailable, refused.message)

        active = null
        assertFalse(key.isOpen)
        active = reviewedBy
        assertTrue(key.isOpen)
        assertTrue(WalletSigningService().signSingleSig(kat06, key) is WalletSigningService.SigningResult.Success)
    }

    @Test
    fun aWalletWipedBeforeTheReviewLeavesItUncheckedAndSaysSo() {
        // V-D4: as rc1 did. The review said "Failed to access wallet keys" for a while instead,
        // with every output as someone else's and nothing to say they had not been checked
        val wallet = opened()
        // What a session end does to the state, before the wallet forgets it
        val key = wallet.signingKey()
        wallet.getActiveWalletState()!!.wipe()
        assertEquals(2, wallet.getPsbtDetails(kat06, key)?.outputs?.size)
        assertNull(wallet.classifyPsbtOutputs(kat06, key))
        assertEquals(WALLET_CHECK_FAILED, wallet.signingRefusal(kat06, key)?.message)
        // Whatever the PSBT is: one the gate refuses by itself is not blamed either
        assertEquals(WALLET_CHECK_FAILED, wallet.signingRefusal(Kat06.write(Kat06.falseChangeClaim()), key)?.message)
        // And nothing is signed
        val signing = wallet.signPsbt(kat06, key) as Wallet.PsbtSigningResult.Failure
        assertEquals(keysUnavailable, signing.message)
    }

    @Test
    fun unreadableTextIsNoReviewAndNoSignature() {
        val wallet = opened()
        val damaged = kat06.substring(0, 40) + "*" + kat06.substring(40)
        val key = wallet.signingKey()
        assertNull(wallet.getPsbtDetails(damaged, key))
        assertNull(wallet.classifyPsbtOutputs(damaged, key))
        assertEquals(PsbtSigner.UNREADABLE, wallet.signingRefusal(damaged, key)?.message)
    }

    @Test
    fun withoutAnOpenWalletNoOutputIsTheWalletsAndNothingIsSigned() {
        val wallet = Wallet(Sessions())
        val key = wallet.signingKey()
        assertFalse(key.isOpen)
        assertNull(wallet.classifyPsbtOutputs(kat06, key))
        assertEquals(WALLET_CHECK_FAILED, wallet.signingRefusal(kat06, key)?.message)
        assertEquals(keysUnavailable, (wallet.signPsbt(kat06, key) as Wallet.PsbtSigningResult.Failure).message)
    }
}
