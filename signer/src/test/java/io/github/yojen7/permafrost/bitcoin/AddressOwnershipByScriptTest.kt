package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.internal.PsbtOutputClassifier
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope
import io.github.yojen7.permafrost.signer.internal.findScripts
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.pay2sh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Whether an output is the wallet's is decided by its whole script, not by the key it pays. */
class AddressOwnershipByScriptTest {

    private fun accountKey(path: String) = Kat06.master.derivePrivateKey(KeyPath(path)).extendedPublicKey

    @Test
    fun aBase58OutputForTheWalletsOwnKeyIsExternal() {
        // The wallet's change key paid in a script the wallet doesn't make
        val path = "m/84'/0'/0'"
        val key = accountKey(path).derivePublicKey(1L).derivePublicKey(0L).publicKey
        for ((type, script) in listOf("P2PKH" to Script.pay2pkh(key), "P2SH-P2WPKH" to Script.pay2sh(Script.pay2wpkh(key)))) {
            val payment = TxOut(Satoshi(10_000), script)
            val psbt = Psbt(Transaction(2, listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0L), ByteVector.empty, 0xfffffffdL)), listOf(payment), 0))
            val ownership = PsbtOutputClassifier.classify(psbt, walletKey(Kat06.master), SingleSigSigningScope(KeyPath(path)))!!
            assertEquals(type, listOf(PsbtOutputOwnership.External), ownership)
        }
    }

    @Test
    fun aScanThatCannotDeriveAnAddressFailsInsteadOfSkippingIt() {
        val account = accountKey("m/84'/0'/0'")
        val script = TxOut(Satoshi(10_000), Script.pay2wpkh(account.publicKey)).publicKeyScript
        // At the depth limit neither branch can be derived; one above it, no address can
        for (depth in listOf(255, 254)) {
            assertThrows(IllegalArgumentException::class.java) { findScripts(setOf(script), account.copy(depth = depth)) }
        }
    }
}
