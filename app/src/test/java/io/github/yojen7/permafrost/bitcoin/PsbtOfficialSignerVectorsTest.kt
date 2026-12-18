package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.data.model.SigningRefusal
import io.github.yojen7.permafrost.domain.service.psbt.PsbtAnalyzer
import io.github.yojen7.permafrost.domain.service.psbt.SigningGate
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.domain.service.psbt.SingleSigSigningScope
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.signerCheckVectors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PsbtOfficialSignerVectorsTest {

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "), "")
    )
    private val scope = SingleSigSigningScope(KeyPath("m/84'/1'/0'"), ScriptType.P2WPKH)

    @Test
    fun officialSignerCheckVectorsAreRefusedByTheAppGate() {
        assertEquals(4, signerCheckVectors.size)
        signerCheckVectors.forEachIndexed { index, vector ->
            val decoded = Psbt.read(ByteVector(vector.hex))
            assertTrue("vector $index must parse", decoded.isRight)
            val refusal = SigningGate.check(decoded.right!!, master, isTestnet = true, scope = scope)
            // Each spends an input that is not native segwit, which the gate refuses as a whole
            assertEquals("vector $index", Either.Left(SigningRefusal(PsbtAnalyzer.UNSUPPORTED_INPUT_REFUSAL)), refusal)
        }
    }
}
