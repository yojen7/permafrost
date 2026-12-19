package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.LegacyMnemonicCode
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.SignPsbtResult
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.Signed
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `Signer.sign` and `PsbtSigner.signPsbt` under it, the entry point the app calls (F-150): the
 * steps after the last signature, which ran only on a device while the result was encoded by the
 * platform. On the KAT kit's cases ([KatKit], public test data).
 */
class PsbtSignerEntryTest {

    private val testnet = "m/84'/1'/0'"
    private val kat06 = KatKit.case("kat-06")
    private val gone = SigningRefusal(WALLET_CHECK_FAILED)

    private fun master(case: KatKit.Case): DeterministicWallet.ExtendedPrivateKey {
        val wallet = KatKit.wallet(case.wallet)
        return DeterministicWallet.generate(LegacyMnemonicCode.toSeed(wallet.mnemonic.split(" "), wallet.passphrase))
    }

    private fun ByteVector.isZeroed() = size() > 0 && toByteArray().all { it == 0.toByte() }

    /** bitcoin-kmp's signer, with every signature it hands back kept in [made]. */
    private fun recording(made: MutableList<ByteVector>): (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> =
        { unsigned, key, index -> unsigned.sign(key, index).also { result -> result.right?.let { made += it.sig } } }

    private fun bytes(base64: String) = java.util.Base64.getDecoder().decode(base64)

    /** kat-06's wallet key, which answers "open" as [open] says each time it is asked. */
    private fun key(isTestnet: Boolean = true, open: () -> Boolean = { true }): WalletKey {
        val key = walletKey(master(kat06), isTestnet)
        return object : WalletKey by key {
            override val isOpen: Boolean get() = open()
        }
    }

    private fun sign(
        psbt: ByteArray = bytes(kat06.unsignedPsbt),
        key: WalletKey = key(),
        signInput: (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, k, index -> unsigned.sign(k, index) },
    ) = PsbtSigner.signPsbt(psbt, key, scope = singleSigScope(testnet), signInput = signInput)

    private fun assertSigned(label: String, expectedBase64: String, result: Signed) {
        assertTrue("$label: $result", result is Signed.Ok)
        assertArrayEquals(label, bytes(expectedBase64), (result as Signed.Ok).psbt)
    }

    @Test
    fun everySignedCaseOfTheKitComesBackAsTheKitsBytes() {
        // kat-03 and kat-04 carry a signed PSBT too, from when Sign Anyway signed them: refused today
        val signedCases = KatKit.cases.filter { it.expect == "sign" }
        assertEquals(listOf("kat-01", "kat-02", "kat-06", "kat-07"), signedCases.map { it.id })
        for (case in signedCases) {
            // Through the door the app uses, which works the scope out from the key
            assertSigned(case.id, case.signedPsbt!!, Signer.sign(bytes(case.unsignedPsbt), walletKey(master(case), true)))
        }
    }

    @Test
    fun aWalletGoneOnceThePsbtIsWrittenReleasesNothingAndZeroesTheSignatures() {
        // The key is asked three times: before anything, after the last signature, and again
        // once the PSBT is written
        val made = ArrayList<ByteVector>()
        var asked = 0
        val result = sign(key = key { ++asked < 3 }, signInput = recording(made))
        assertEquals(Signed.Refused(gone), result)
        assertEquals(3, asked)
        assertEquals(1, made.size)
        assertTrue(made.single().isZeroed())
    }

    @Test
    fun aWalletGoneAfterTheLastSignatureReleasesNothingAndZeroesTheSignatures() {
        val made = ArrayList<ByteVector>()
        var asked = 0
        val result = sign(key = key { ++asked < 2 }, signInput = recording(made))
        assertEquals(Signed.Refused(gone), result)
        assertEquals(2, asked)
        assertTrue(made.single().isZeroed())
    }

    @Test
    fun aWalletAlreadyGoneSignsNothingWhateverThePsbtIs() {
        val made = ArrayList<ByteVector>()
        for (psbt in listOf(bytes(kat06.unsignedPsbt), ByteArray(0), "not a PSBT".toByteArray())) {
            assertEquals(Signed.Refused(gone), sign(psbt, key { false }, recording(made)))
        }
        assertTrue(made.isEmpty())
    }

    @Test
    fun aReleasedSignatureIsLeftAsItIs() {
        val made = ArrayList<ByteVector>()
        assertSigned("kat-06", kat06.signedPsbt!!, sign(signInput = recording(made)))
        assertEquals(1, made.size)
        assertTrue(made.none { it.isZeroed() })
    }

    @Test
    fun bytesThatAreNoPsbtAreRefusedAsUnreadable() {
        val unsigned = bytes(kat06.unsignedPsbt)
        for (psbt in listOf(ByteArray(0), "hello".toByteArray(), kat06.unsignedPsbt.toByteArray(), unsigned.copyOf(unsigned.size - 6))) {
            assertEquals("${psbt.size} bytes", Signed.Refused(SigningRefusal(PsbtSigner.UNREADABLE)), sign(psbt))
        }
    }

    @Test
    fun anExceptionWhileSigningIsRefusedAsUnreadableWithItsTextKeptBack() {
        val result = sign(signInput = { _, _, _ -> throw IllegalStateException("internal detail") })
        assertEquals(Signed.Refused(SigningRefusal("Couldn't read this PSBT, so nothing was signed.")), result)
    }

    @Test
    fun theGatesRefusalComesBackAsItIs() {
        val mainnet = Signer.sign(bytes(kat06.unsignedPsbt), walletKey(master(kat06), isTestnet = false))
        assertEquals(Signed.Refused(SigningRefusal(SigningGate.TESTNET_PSBT)), mainnet)
    }
}
