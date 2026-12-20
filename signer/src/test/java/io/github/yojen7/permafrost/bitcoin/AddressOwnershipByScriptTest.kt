package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.internal.OutputScripts
import io.github.yojen7.permafrost.signer.internal.PsbtOutputClassifier
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.Block
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Whether an address is the wallet's is decided by its output script, not by its text. Base58 is
 * case-sensitive: a string that differs from a wallet address only in the case of one letter is
 * another address (or, as here, none), and must never be reported as the wallet's. Bech32 is read
 * in either case, as BIP-173 allows, but not in mixed case.
 */
class AddressOwnershipByScriptTest {

    private val abandon = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private fun master(words: String) = DeterministicWallet.generate(io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(words.split(" "), ""))

    private fun accountKey(path: String) = master(abandon).derivePrivateKey(KeyPath(path)).extendedPublicKey

    @Test
    fun aBase58OutputForTheWalletsOwnKeyIsExternal() {
        // The wallet's change key paid in a script the wallet doesn't make, or a case variant of it
        val path = "m/84'/0'/0'"
        val key = accountKey(path).derivePublicKey(1L).derivePublicKey(0L).publicKey
        val chain = Block.LivenetGenesisBlock.hash
        for (address in listOf(key.p2pkhAddress(chain), key.p2shOfP2wpkhAddress(chain))) {
            val payment = TxOut(Satoshi(10_000), OutputScripts.scriptOf(address, chain)!!)
            val psbt = Psbt(Transaction(2, listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0L), ByteVector.empty, 0xfffffffdL)), listOf(payment), 0))
            val ownership = PsbtOutputClassifier.classify(psbt, walletKey(master(abandon)), SingleSigSigningScope(KeyPath(path)))!!
            assertEquals(address, listOf(PsbtOutputOwnership.External), ownership)
        }
    }
}
