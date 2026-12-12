package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.domain.bitcoin.carried.SignPolicy
import com.gorunjinian.metrovault.domain.bitcoin.carried.SignRefusal
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.MnemonicCode
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.SigHash
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxId
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Global
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.Output
import fr.acinq.bitcoin.psbt.Psbt
import fr.acinq.bitcoin.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The signing policy Permafrost carries from vaultovich ([SignPolicy]), on its own: bitcoin-kmp's
 * `Psbt.sign` would sign each of these inputs, and the policy refuses it before it is asked. The
 * signing gate (`SigningGate`) refuses them all first; these are the second line.
 */
class SignPolicyTest {

    private val master = DeterministicWallet.generate(
        MnemonicCode.toSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "), "")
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

    private val strict = SignPolicy()

    /** The premise of each case: bitcoin-kmp itself signs it. */
    private fun librarySigns(psbt: Psbt, priv: fr.acinq.bitcoin.PrivateKey = key) = psbt.sign(priv, 0) is Either.Right

    @Test
    fun anOrdinaryInputPasses() {
        assertNull(strict.refusal(psbt(), key, 0))
        assertNull(SignPolicy(trustWitnessUtxo = true).refusal(psbt(previous = null), key, 0))
        assertTrue(librarySigns(psbt()))
    }

    @Test
    fun aSegwitInputWithoutItsPreviousTransactionIsRefusedUnlessTrusted() {
        assertTrue(librarySigns(psbt(previous = null)))
        assertEquals(SignRefusal.MissingNonWitnessUtxo(0), strict.refusal(psbt(previous = null), key, 0))
    }

    @Test
    fun aWitnessUtxoThatDisagreesWithThePreviousTransactionIsRefused() {
        // Built in memory: the reader refuses such bytes, an Input constructor does not
        val lie = TxOut(Satoshi(5_000_000), coin.publicKeyScript)
        assertTrue(librarySigns(psbt(utxo = lie)))
        assertEquals(
            SignRefusal.InvalidNonWitnessUtxo("non-witness utxo output does not match witness utxo"),
            strict.refusal(psbt(utxo = lie), key, 0)
        )
    }

    @Test
    fun sighashTypesOtherThanAllAreRefused() {
        for (type in listOf(SigHash.SIGHASH_NONE, SigHash.SIGHASH_SINGLE, SigHash.SIGHASH_ALL or SigHash.SIGHASH_ANYONECANPAY)) {
            assertTrue(librarySigns(psbt(sighash = type)))
            assertEquals(SignRefusal.SighashTypeNotAllowed(0, type), strict.refusal(psbt(sighash = type), key, 0))
        }
        // Undefined for ECDSA: SIGHASH_DEFAULT is Taproot's, the rest are no type at all
        for (type in listOf(SigHash.SIGHASH_DEFAULT, 0x41, 0x101, -1)) {
            assertEquals(SignRefusal.UnsupportedSighashType(0, type), strict.refusal(psbt(sighash = type), key, 0))
        }
        // SIGHASH_SINGLE with no output of its index, were it allowed
        val single = SignPolicy(allowedSighashTypes = setOf(SigHash.SIGHASH_SINGLE))
        assertEquals(SignRefusal.SighashSingleWithoutMatchingOutput(0), single.refusal(psbt(sighash = SigHash.SIGHASH_SINGLE, outputs = 0), key, 0))
    }

    @Test
    fun aKeyTheScriptDoesNotNameIsRefused() {
        assertTrue(librarySigns(psbt(), stranger))
        assertEquals(SignRefusal.KeyDoesNotMatchInput(0), strict.refusal(psbt(), stranger, 0))
    }

    @Test
    fun anythingButANativeSegwitInputIsRefused() {
        val p2wsh = TxOut(Satoshi(50_000), Script.pay2wsh(Script.pay2pkh(key.publicKey())))
        val p2sh = TxOut(Satoshi(50_000), Script.pay2sh(Script.pay2wpkh(key.publicKey())))
        val witnessV2 = TxOut(Satoshi(50_000), ByteVector("5214" + "11".repeat(20)))
        for (utxo in listOf(p2wsh, p2sh, witnessV2)) {
            val refusal = SignPolicy(trustWitnessUtxo = true).refusal(psbt(utxo = utxo, previous = null), key, 0)
            assertTrue("$utxo: $refusal", refusal is SignRefusal.CannotSignInput)
        }
        // bitcoin-kmp signs a version 2 witness program with BIP-143 over its own script
        assertTrue(librarySigns(psbt(utxo = witnessV2, previous = null)))
    }
}
