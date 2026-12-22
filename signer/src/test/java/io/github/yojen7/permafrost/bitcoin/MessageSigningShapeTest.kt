package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.MESSAGE_SIGNING_REFUSAL
import io.github.yojen7.permafrost.signer.internal.MessageSigningShape
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.btc.Bitcoin
import io.github.yojen7.permafrost.btc.Block
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.ByteVector64
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.byteVector
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import io.github.yojen7.permafrost.btc.psbt.DataEntry
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.OP_RETURN
import io.github.yojen7.permafrost.btc.OP_PUSHDATA
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.ScriptElt
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope

/**
 * Sign PSBT's refusal of a BIP-322 `to_sign`, by its shape rather than by the PSBT's message field,
 * which a coordinator can leave out. The signing gate (`SigningGate`) refuses whatever
 * [MessageSigningShape] matches: Permafrost signs no messages. Below that, bitcoin-kmp signs either.
 */
class MessageSigningShapeTest {

    private val master = Kat06.master
    private val accountPath = KeyPath("m/84'/0'/0'")
    private val fingerprint = master.fingerprint()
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
        val toSign = Bip322Fixture.toSign(toSpend).copy(version = version)
        val label = DataEntry(ByteVector(byteArrayOf(Bip322Fixture.PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE)), ByteVector(text.encodeToByteArray()))
        return psbt(toSign, listOf(witnessInput(toSpend.txOut[0], receiveKey)), if (labeled) listOf(label) else emptyList())
    }

    /** BIP-322's virtual funding transaction for [text] to [address]. */
    private fun toSpend(text: String = message) = Bip322Fixture.toSpend(ByteVector(Script.write(Script.pay2wpkh(receiveKey.first))), text)

    private fun sign(psbt: Psbt) = PsbtSigner.signParsedPsbt(
        psbt, walletKey(master, false), scope = SingleSigSigningScope(accountPath),
    )

    /** What bitcoin-kmp itself makes of input 0 of [psbt], signed with the wallet's receive key. */
    private fun librarySigns(psbt: Psbt): Psbt? {
        val key = master.derivePrivateKey(receiveKey.second.keyPath).privateKey
        return (psbt.sign(key, 0) as? Either.Right)?.value?.psbt
    }

    /**
     * Whether input 0 of the signed message PSBT [signed] is a valid BIP-322 "simple" signature
     * for [toSpend]'s P2WPKH address and message: `to_sign` spends `to_spend`'s output, which pays
     * the signing key, and the signature verifies over that input's BIP-143 hash.
     */
    private fun verifies(signed: Psbt, toSpend: Transaction): Boolean {
        val (publicKey, signature) = signed.inputs[0].partialSigs.entries.singleOrNull() ?: return false
        val tx = signed.global.tx
        val spent = toSpend.txOut[0]
        if (tx.txIn[0].outPoint != OutPoint(toSpend.txid, 0L) || spent.publicKeyScript != Script.write(Script.pay2wpkh(publicKey)).byteVector()) return false
        val der = signature.toByteArray()
        val hash = tx.hashForSigning(0, Script.pay2pkh(publicKey), der.last().toInt() and 0xff, spent.amount)
        return runCatching { Crypto.verifySignature(hash, ByteVector64(Secp256k1.der2compact(der.copyOfRange(0, der.size - 1))), publicKey) }
            .getOrDefault(false)
    }

    @Test
    fun anUnlabeledMessageRequestIsRefusedBySignPsbt() {
        val request = messageRequest(labeled = false)
        assertTrue(
            "premise: without its label it reads as a transaction",
            request.global.unknown.none { it.key[0] == Bip322Fixture.PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE }
        )
        // bitcoin-kmp would sign it, and the signature is a BIP-322 signature for the message
        val signed = librarySigns(request)
        assertNotNull("premise: bitcoin-kmp signs it", signed)
        assertEquals(Either.Right(address), Bitcoin.addressFromPublicKeyScript(chain, Script.parse(toSpend().txOut[0].publicKeyScript)))
        assertTrue(verifies(signed!!, toSpend()))

        assertTrue(MessageSigningShape.matches(request))
        assertEquals(Either.Left(SigningRefusal(MESSAGE_SIGNING_REFUSAL)), sign(request))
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
        val base = Bip322Fixture.toSign(toSpend)
        val toSign = base.copy(version = 2, txIn = base.txIn + TxIn(OutPoint(coinTx.txid, 0L), ByteVector.empty, 0L))
        val request = psbt(toSign, listOf(witnessInput(toSpend.txOut[0], receiveKey, toSpend), witnessInput(coin, null, coinTx)))

        // bitcoin-kmp would sign ours
        assertEquals(1, librarySigns(request)?.inputs?.get(0)?.partialSigs?.size)

        assertTrue(MessageSigningShape.matches(request))
        assertEquals(Either.Left(SigningRefusal(MESSAGE_SIGNING_REFUSAL)), sign(request))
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
