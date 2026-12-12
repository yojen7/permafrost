package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.data.model.SigningRefusal
import com.gorunjinian.metrovault.domain.service.psbt.MessageSigningShape
import com.gorunjinian.metrovault.domain.service.psbt.PsbtSigner
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils
import com.gorunjinian.vaultovich.Bip322
import com.gorunjinian.vaultovich.Block
import com.gorunjinian.vaultovich.ByteVector
import com.gorunjinian.vaultovich.ByteVector32
import com.gorunjinian.vaultovich.DataEntry
import com.gorunjinian.vaultovich.DeterministicWallet
import com.gorunjinian.vaultovich.Global
import com.gorunjinian.vaultovich.Input
import com.gorunjinian.vaultovich.KeyPath
import com.gorunjinian.vaultovich.KeyPathWithMaster
import com.gorunjinian.vaultovich.MnemonicCode
import com.gorunjinian.vaultovich.OP_RETURN
import com.gorunjinian.vaultovich.OP_PUSHDATA
import com.gorunjinian.vaultovich.OutPoint
import com.gorunjinian.vaultovich.Output
import com.gorunjinian.vaultovich.Psbt
import com.gorunjinian.vaultovich.PublicKey
import com.gorunjinian.vaultovich.Satoshi
import com.gorunjinian.vaultovich.Script
import com.gorunjinian.vaultovich.ScriptElt
import com.gorunjinian.vaultovich.ScriptType
import com.gorunjinian.vaultovich.SignPolicy
import com.gorunjinian.vaultovich.Transaction
import com.gorunjinian.vaultovich.TxId
import com.gorunjinian.vaultovich.TxIn
import com.gorunjinian.vaultovich.TxOut
import com.gorunjinian.vaultovich.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.gorunjinian.metrovault.domain.service.psbt.SingleSigSigningScope

/**
 * Sign PSBT's refusal of a BIP-322 `to_sign`, by its shape rather than by the PSBT's message field,
 * which a coordinator can leave out. The signing gate (`SigningGate`) refuses whatever
 * [MessageSigningShape] matches: Permafrost signs no messages. Below that, vaultovich signs either.
 */
class MessageSigningShapeTest {

    private val master = DeterministicWallet.generate(
        MnemonicCode.toSeed(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
            ""
        )
    )
    private val accountPath = KeyPath("m/84'/0'/0'")
    private val accountKey = master.derivePrivateKey(accountPath)
    private val fingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey)
    private fun ours(branch: Long, index: Long): Pair<PublicKey, KeyPathWithMaster> {
        val path = accountPath.append(listOf(branch, index))
        return master.derivePrivateKey(path).publicKey to KeyPathWithMaster(fingerprint, path)
    }
    private val receiveKey = ours(0, 0)
    private val stranger: PublicKey = DeterministicWallet.generate(ByteArray(32) { 5 }).publicKey

    private val chain = Block.LivenetGenesisBlock.hash
    private val address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private val message = "I authorize the transfer of my account to the bearer of this signature."

    /** An input spending [utxo]: ours when it names [key], and carrying [previousTx] when given. */
    private fun witnessInput(
        utxo: TxOut,
        key: Pair<PublicKey, KeyPathWithMaster>?,
        previousTx: Transaction? = null,
    ) = Input.WitnessInput.PartiallySignedWitnessInput(
        utxo, previousTx, null, emptyMap(), listOfNotNull(key).toMap(),
        null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
    )

    /** The PSBT written and read back, as the app receives it. */
    private fun psbt(tx: Transaction, inputs: List<Input>, unknown: List<DataEntry> = emptyList()): Psbt {
        val written = Psbt(
            Global(0, tx, emptyList(), unknown),
            inputs,
            tx.txOut.map { Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()) }
        )
        val read = Psbt.read(Psbt.write(written).toByteArray())
        assertTrue("premise: the PSBT decodes: $read", read is Either.Right)
        return (read as Either.Right).value
    }

    /** A message-signing PSBT for [text] to [address], as Sparrow writes it, with its message field or without. */
    private fun messageRequest(labeled: Boolean, version: Long = 0, text: String = message): Psbt {
        val toSpend = toSpend(text)
        val toSign = Bip322.toSign(toSpend).copy(version = version)
        val label = DataEntry(ByteVector(byteArrayOf(Bip322.PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE)), ByteVector(text.encodeToByteArray()))
        return psbt(toSign, listOf(witnessInput(toSpend.txOut[0], receiveKey)), if (labeled) listOf(label) else emptyList())
    }

    /** BIP-322's virtual funding transaction for [text] to [address]. */
    private fun toSpend(text: String = message) = Bip322.toSpend(ByteVector(Script.write(Script.pay2wpkh(receiveKey.first))), text)

    private fun sign(psbt: Psbt) = PsbtSigner.signParsedPsbt(
        psbt, master, isTestnet = false, scope = SingleSigSigningScope(accountPath, ScriptType.P2WPKH),
    )

    /** What vaultovich itself makes of input 0 of [psbt], signed with the wallet's receive key. */
    private fun librarySigns(psbt: Psbt): Psbt? {
        val key = master.derivePrivateKey(receiveKey.second.keyPath).privateKey
        return (psbt.sign(key, 0, SignPolicy(trustWitnessUtxo = true)) as? Either.Right)?.value?.psbt
    }

    @Test
    fun anUnlabeledMessageRequestIsRefusedBySignPsbt() {
        val request = messageRequest(labeled = false)
        assertNull("premise: without its label it reads as a transaction", Bip322.parseMessagePsbt(request, chain))
        // vaultovich would sign it, and the signature is a BIP-322 signature for the message
        val signed = librarySigns(request)
        assertNotNull("premise: vaultovich signs it", signed)
        val signature = Bip322.signatureFromSignedMessagePsbt(signed!!)
        assertNotNull(signature)
        assertTrue(Bip322.verifySimple(address, message, signature!!, chain))

        assertTrue(MessageSigningShape.matches(request))
        assertEquals(Either.Left(SigningRefusal(MessageSigningShape.REFUSAL)), sign(request))
    }

    @Test
    fun aLabeledRequestOrOneWithAnotherVersionIsRefusedToo() {
        assertTrue(MessageSigningShape.matches(messageRequest(labeled = true)))
        // BIP-322's full format allows another version: it still spends and pays nothing
        assertTrue(MessageSigningShape.matches(messageRequest(labeled = false, version = 2)))
    }

    @Test
    fun aProofOfFundsRequestIsRefusedToo() {
        // The full format may add inputs holding coins, as proof of funds; here a stranger's, with
        // its previous transaction. The to_spend input still declares 0 sat: the signature commits
        // to its amount, and a verifier takes that from to_spend
        val toSpend = toSpend()
        val coin = TxOut(Satoshi(10_000), Script.pay2wpkh(stranger))
        val coinTx = Transaction(2, listOf(TxIn(OutPoint(TxId(ByteVector32.One), 0L), ByteVector.empty, 0L)), listOf(coin), 0)
        val base = Bip322.toSign(toSpend)
        val toSign = base.copy(version = 2, txIn = base.txIn + TxIn(OutPoint(coinTx.txid, 0L), ByteVector.empty, 0L))
        val request = psbt(toSign, listOf(witnessInput(toSpend.txOut[0], receiveKey, toSpend), witnessInput(coin, null, coinTx)))

        // vaultovich would sign ours
        assertEquals(1, librarySigns(request)?.inputs?.get(0)?.partialSigs?.size)

        assertTrue(MessageSigningShape.matches(request))
        assertEquals(Either.Left(SigningRefusal(MessageSigningShape.REFUSAL)), sign(request))
    }

    @Test
    fun theRefusalPointsNowhere() {
        // There is no Sign Message screen to send the user to
        assertFalse(MessageSigningShape.REFUSAL.contains("Sign/Verify Message"))
        assertTrue(MessageSigningShape.REFUSAL.contains("doesn't sign messages"))
    }

    @Test
    fun ordinarySpendsAreNotMessageRequests() {
        val funding = TxIn(OutPoint(TxId(ByteVector32.Zeroes), 1L), ByteVector.empty, 0xfffffffdL)
        val coin = TxOut(Satoshi(50_000), Script.pay2wpkh(receiveKey.first))
        val ourInput = witnessInput(coin, receiveKey)
        val change = TxOut(Satoshi(19_800), Script.pay2wpkh(ours(1, 0).first))
        fun spend(version: Long, vararg outputs: TxOut) = psbt(Transaction(version, listOf(funding), outputs.toList(), 0), listOf(ourInput))

        // A BIP-84 payment with change, as Sparrow builds it
        assertFalse(MessageSigningShape.matches(spend(2, TxOut(Satoshi(30_000), Script.pay2wpkh(stranger)), change)))
        assertFalse(MessageSigningShape.matches(spend(1, TxOut(Satoshi(30_000), Script.pay2wpkh(stranger)), change)))
        // An OP_RETURN note next to change, and coins given up entirely to the fee
        val note: List<ScriptElt> = listOf(OP_RETURN, OP_PUSHDATA("hello".encodeToByteArray()))
        assertFalse(MessageSigningShape.matches(spend(2, TxOut(Satoshi(0), note), change)))
        assertFalse(MessageSigningShape.matches(spend(2, TxOut(Satoshi(0), listOf(OP_RETURN)))))
    }
}
