package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope

/**
 * Coins of the test mnemonic's wallet, on mainnet (m/84'/0'/0') or testnet (m/84'/1'/0'), and PSBTs
 * that spend them: the base of the signing tests. Public test data only: never use these keys for
 * real funds.
 */
abstract class SpendFixture(isTestnet: Boolean) {

    protected val wallet = walletKey(Kat06.master, isTestnet)

    /** The key of receive address [index]. */
    protected fun key(index: Int): DeterministicWallet.ExtendedPrivateKey =
        Kat06.master.derivePrivateKey(wallet.accountPath.append(listOf(0L, index.toLong())))

    /** A coin at receive address [index]: output 0 of this transaction. */
    protected fun coin(index: Int, amount: Long) = Transaction(
        2,
        listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
        listOf(TxOut(Satoshi(amount), Script.pay2wpkh(key(index).publicKey))),
        0
    )

    /** The input that spends [coin], naming the key of receive address [index]. */
    protected fun input(coin: Transaction, index: Int, withPrevTx: Boolean = true) =
        Input.WitnessInput.PartiallySignedWitnessInput(
            coin.txOut[0], if (withPrevTx) coin else null, null, emptyMap(),
            mapOf(key(index).publicKey to KeyPathWithMaster(Kat06.fingerprint, wallet.accountPath.append(listOf(0L, index.toLong())))),
            null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )

    protected fun psbt(coins: List<Transaction>, inputs: List<Input>, txOuts: List<TxOut>): Psbt {
        val tx = Transaction(2, coins.map { TxIn(OutPoint(it, 0L), ByteVector.empty, 0xfffffffdL) }, txOuts, 0)
        val outputs = txOuts.map { Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()) }
        return Psbt(Global(0, tx, emptyList(), emptyList()), inputs, outputs)
    }

    protected fun sign(psbt: Psbt) =
        PsbtSigner.signParsedPsbt(psbt, wallet, scope = SingleSigSigningScope(wallet.accountPath))
}
