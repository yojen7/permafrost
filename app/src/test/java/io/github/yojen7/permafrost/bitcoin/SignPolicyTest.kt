package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.domain.bitcoin.carried.SignPolicy
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.btc.pay2sh
import io.github.yojen7.permafrost.btc.pay2wsh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The signing policy Permafrost carries from vaultovich ([SignPolicy]), on its own: bitcoin-kmp's
 * `Psbt.sign` signs only native P2WPKH inputs, and the policy refuses everything else before it is asked. The
 * signing gate (`SigningGate`) refuses them all first; this is the second line.
 */
class SignPolicyTest {

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "), "")
    )
    private val key = master.derivePrivateKey(KeyPath("m/84'/1'/0'/0/0")).privateKey
    private val stranger = DeterministicWallet.generate(ByteArray(32) { 7 }).privateKey

    private val coin = TxOut(Satoshi(50_000), Script.pay2wpkh(key.publicKey()))
    private val prevTx = Transaction(
        2, listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)), listOf(coin), 0
    )

    private fun psbt(
        utxo: TxOut = coin,
        previous: Transaction? = prevTx,
        sighash: Int? = null,
        outputs: Int = 1,
    ): Psbt {
        val tx = Transaction(
            2,
            listOf(TxIn(OutPoint(prevTx, 0L), ByteVector.empty, 0xfffffffdL)),
            List(outputs) { TxOut(Satoshi(49_000L / outputs), Script.pay2wpkh(stranger.publicKey())) },
            0
        )
        val input = Input.WitnessInput.PartiallySignedWitnessInput(
            utxo, previous, sighash, emptyMap(), emptyMap(),
            null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        return Psbt(Global(0, tx, emptyList(), emptyList()), listOf(input), List(outputs) { Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()) })
    }

    private fun refusal(psbt: Psbt, key: io.github.yojen7.permafrost.btc.PrivateKey = this.key, trustWitnessUtxo: Boolean = false) =
        SignPolicy.refusal(psbt, key, 0, trustWitnessUtxo)

    /** The premise of each case: bitcoin-kmp itself signs it. */
    private fun librarySigns(psbt: Psbt, priv: io.github.yojen7.permafrost.btc.PrivateKey = key) = psbt.sign(priv, 0) is Either.Right

    private fun other(reason: String) = InputSigningRefusal.Other(0, reason)

    @Test
    fun anOrdinaryInputPasses() {
        assertNull(refusal(psbt()))
        assertNull(refusal(psbt(previous = null), trustWitnessUtxo = true))
        assertNull(refusal(psbt(sighash = SigHash.SIGHASH_ALL)))
        assertTrue(librarySigns(psbt()))
    }

    @Test
    fun aSegwitInputWithoutItsPreviousTransactionIsRefusedUnlessTrusted() {
        assertTrue(librarySigns(psbt(previous = null)))
        assertEquals(InputSigningRefusal.MissingPreviousTransaction(0), refusal(psbt(previous = null)))
    }

    @Test
    fun aPreviousTransactionThatDisagreesWithTheInputIsRefused() {
        // Built in memory: the reader refuses such bytes, an Input constructor does not
        val lie = TxOut(Satoshi(5_000_000), coin.publicKeyScript)
        assertTrue(librarySigns(psbt(utxo = lie)))
        assertEquals(other(SignPolicy.PREVIOUS_TRANSACTION_MISMATCH), refusal(psbt(utxo = lie)))
        val another = prevTx.copy(lockTime = 1)
        assertEquals(other(SignPolicy.PREVIOUS_TRANSACTION_MISMATCH), refusal(psbt(previous = another)))
    }

    @Test
    fun everySighashTypeButAllIsRefused() {
        // Defined for ECDSA but not SIGHASH_ALL, and not defined at all: SIGHASH_DEFAULT is Taproot's,
        // 0x101 has SIGHASH_ALL's low byte but the digest commits to all 32 bits, and the signed-parse
        // artefacts of PSBT_IN_SIGHASH_TYPE
        val types = listOf(0x02, 0x03, 0x81, 0x82, 0x83) +
            listOf(0x00, 0x80, 0x41, 0x84, 0x101, 0xFF, -1, Int.MIN_VALUE, Int.MAX_VALUE)
        for (type in types) {
            assertEquals("0x${type.toUInt().toString(16)}", InputSigningRefusal.SighashNotAllowed(0, type), refusal(psbt(sighash = type)))
        }
        for (type in listOf(SigHash.SIGHASH_NONE, SigHash.SIGHASH_SINGLE, SigHash.SIGHASH_ALL or SigHash.SIGHASH_ANYONECANPAY)) {
            assertTrue(librarySigns(psbt(sighash = type)))
        }
    }

    @Test
    fun aKeyTheInputDoesNotPayIsRefused() {
        assertTrue(librarySigns(psbt(), stranger))
        assertEquals(other(SignPolicy.NOT_THIS_KEYS_P2WPKH), refusal(psbt(), stranger))
    }

    @Test
    fun anythingButANativeSegwitInputIsRefused() {
        val p2wsh = TxOut(Satoshi(50_000), Script.pay2wsh(Script.pay2pkh(key.publicKey())))
        val p2sh = TxOut(Satoshi(50_000), Script.pay2sh(Script.pay2wpkh(key.publicKey())))
        val witnessV2 = TxOut(Satoshi(50_000), ByteVector("5214" + key.publicKey().hash160().joinToString("") { "%02x".format(it) }))
        for (utxo in listOf(p2wsh, p2sh, witnessV2)) {
            assertEquals("$utxo", other(SignPolicy.NOT_THIS_KEYS_P2WPKH), refusal(psbt(utxo = utxo, previous = null), trustWitnessUtxo = true))
        }
        // The pruned library refuses a version 2 witness program too.
        assertTrue(psbt(utxo = witnessV2, previous = null).sign(key, 0) is Either.Left)
    }
}
