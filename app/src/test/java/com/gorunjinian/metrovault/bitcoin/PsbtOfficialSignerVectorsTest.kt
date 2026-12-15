package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.domain.bitcoin.carried.ScriptType
import com.gorunjinian.metrovault.domain.service.psbt.SigningGate
import com.gorunjinian.metrovault.domain.service.psbt.SingleSigSigningScope
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.MnemonicCode
import fr.acinq.bitcoin.psbt.Psbt
import fr.acinq.bitcoin.psbt.signerCheckVectors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PsbtOfficialSignerVectorsTest {

    private val master = DeterministicWallet.generate(
        fr.acinq.bitcoin.LegacyMnemonicCode.toSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "), "")
    )
    private val scope = SingleSigSigningScope(KeyPath("m/84'/1'/0'"), ScriptType.P2WPKH)

    @Test
    fun officialSignerCheckVectorsAreRefusedByTheAppGate() {
        assertEquals(4, signerCheckVectors.size)
        signerCheckVectors.forEachIndexed { index, vector ->
            val decoded = Psbt.read(ByteVector(vector.hex))
            assertTrue("vector $index must parse", decoded.isRight)
            val refusal = SigningGate.check(decoded.right!!, master, isTestnet = true, scope = scope)
            assertTrue("vector $index must be refused", refusal.isLeft)
        }
    }
}
