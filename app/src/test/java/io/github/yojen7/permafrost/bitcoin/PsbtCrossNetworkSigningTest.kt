package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.data.model.SigningRefusal
import io.github.yojen7.permafrost.domain.service.psbt.PsbtSigner
import io.github.yojen7.permafrost.domain.service.psbt.SigningGate
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.ScriptElt
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.data.model.InputSigningRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.yojen7.permafrost.domain.service.psbt.SingleSigSigningScope

/**
 * A wallet signs only for its own network.
 *
 * A transaction carries no network tag, so a signature made by a testnet wallet for the same
 * seed's `m/84'/0'/…` key is valid on mainnet, while the review screen renders every address as
 * `tb1…`. The signer used to derive whatever path the PSBT declared under the wallet's
 * fingerprint. A PSBT that names a key of this seed on the other network's coin type is now
 * refused whole, with a message that says which network it is for.
 */
class PsbtCrossNetworkSigningTest {

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
            ""
        )
    )
    private val fingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey)

    private fun prevTx(script: List<ScriptElt>) = Transaction(
        2,
        listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
        listOf(TxOut(Satoshi(100_000), script)),
        0
    )

    private fun psbtSpending(prevTx: Transaction, input: Input): Psbt {
        val tx = Transaction(
            2,
            listOf(TxIn(OutPoint(prevTx, 0L), ByteVector.empty, 0xfffffffdL)),
            listOf(TxOut(Satoshi(90_000), prevTx.txOut[0].publicKeyScript)),
            0
        )
        val output = Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList())
        return Psbt(Global(0, tx, emptyList(), emptyList()), listOf(input), listOf(output))
    }

    /** A one-input P2WPKH spend of the key at [keyPath], declared with [declaredPath]. */
    private fun p2wpkhSpend(keyPath: String, declaredPath: String = keyPath): Psbt {
        val key = master.derivePrivateKey(KeyPath(keyPath)).publicKey
        val prevTx = prevTx(Script.pay2wpkh(key))
        val input = Input.WitnessInput.PartiallySignedWitnessInput(
            prevTx.txOut[0], prevTx, null, emptyMap(),
            mapOf(key to KeyPathWithMaster(fingerprint, KeyPath(declaredPath))),
            null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        return psbtSpending(prevTx, input)
    }

    private fun sign(psbt: Psbt, accountPath: String, isTestnet: Boolean) = PsbtSigner.signParsedPsbt(
        psbt, master, isTestnet = isTestnet, scope = SingleSigSigningScope(KeyPath(accountPath), ScriptType.P2WPKH),
    )

    private fun signatureCount(psbt: Psbt, accountPath: String, scriptType: ScriptType, isTestnet: Boolean): Int {
        val path = KeyPath(accountPath)
        val result = PsbtSigner.signParsedPsbt(
            psbt, master, isTestnet = isTestnet, scope = SingleSigSigningScope(path, scriptType),
        )
        return when (result) {
            is Either.Left -> 0
            is Either.Right -> result.value.inputs.sumOf { input ->
                input.partialSigs.size + (if (input.taprootKeySignature != null) 1 else 0)
            }
        }
    }

    @Test
    fun testnetWalletDoesNotSignForTheSameSeedsMainnetKey() {
        // The input is a real mainnet coin; the testnet review screen shows its address as tb1…
        val psbt = p2wpkhSpend("m/84'/0'/0'/0/0")
        assertEquals(0, signatureCount(psbt, "m/84'/1'/0'", ScriptType.P2WPKH, isTestnet = true))
        assertEquals(Either.Left(SigningRefusal(SigningGate.MAINNET_PSBT)), sign(psbt, "m/84'/1'/0'", isTestnet = true))
    }

    @Test
    fun mainnetWalletDoesNotSignForTheSameSeedsTestnetKey() {
        // The review screen shows the testnet PSBT's addresses as bc1…; the refusal says why
        val psbt = p2wpkhSpend("m/84'/1'/0'/0/0")
        assertEquals(0, signatureCount(psbt, "m/84'/0'/0'", ScriptType.P2WPKH, isTestnet = false))
        assertEquals(Either.Left(SigningRefusal(SigningGate.TESTNET_PSBT)), sign(psbt, "m/84'/0'/0'", isTestnet = false))
        assertTrue(SigningGate.TESTNET_PSBT.startsWith("This transaction is for testnet"))
    }

    @Test
    fun anotherSeedsKeysOnTheOtherNetworkAreNotThisWalletsCoins() {
        // Only this seed's keys say which network a PSBT is for: another seed's testnet coin is
        // refused as not this wallet's
        val stranger = DeterministicWallet.generate(ByteArray(32) { 3 })
        val key = stranger.derivePrivateKey(KeyPath("m/84'/1'/0'/0/0")).publicKey
        val prevTx = prevTx(Script.pay2wpkh(key))
        val input = Input.WitnessInput.PartiallySignedWitnessInput(
            prevTx.txOut[0], prevTx, null, emptyMap(),
            mapOf(key to KeyPathWithMaster(BitcoinUtils.computeFingerprintLong(stranger.publicKey), KeyPath("m/84'/1'/0'/0/0"))),
            null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        val result = sign(psbtSpending(prevTx, input), "m/84'/0'/0'", isTestnet = false)
        assertEquals(listOf(InputSigningRefusal.NotThisWallet(0)), (result as Either.Left).value.inputs)
    }

    @Test
    fun eachWalletStillSignsForItsOwnNetwork() {
        assertEquals(1, signatureCount(p2wpkhSpend("m/84'/0'/0'/0/0"), "m/84'/0'/0'", ScriptType.P2WPKH, isTestnet = false))
        assertEquals(1, signatureCount(p2wpkhSpend("m/84'/1'/0'/0/0"), "m/84'/1'/0'", ScriptType.P2WPKH, isTestnet = true))
    }

    @Test
    fun ourKeyDeclaredUnderTheOtherCoinTypeIsNotSigned() {
        // The coordinator rewrote the coin type of one of our mainnet keys: the declared path does
        // not derive the declared key, and no sweep looks for it elsewhere (P1). It names the
        // other network, so that is the refusal.
        val psbt = p2wpkhSpend(keyPath = "m/84'/0'/0'/0/3", declaredPath = "m/84'/1'/0'/0/3")
        assertEquals(0, signatureCount(psbt, "m/84'/0'/0'", ScriptType.P2WPKH, isTestnet = false))
        assertEquals(Either.Left(SigningRefusal(SigningGate.TESTNET_PSBT)), sign(psbt, "m/84'/0'/0'", isTestnet = false))
    }
}
