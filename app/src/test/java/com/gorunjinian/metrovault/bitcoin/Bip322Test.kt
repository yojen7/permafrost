package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.vaultovich.Base58
import com.gorunjinian.vaultovich.Bip322
import com.gorunjinian.vaultovich.Block
import com.gorunjinian.vaultovich.PrivateKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BIP-322 simple-signature verification (P2TR key path), pinned to drongo's `Bip322.java` so
 * message signatures interoperate with Sparrow.
 */
class Bip322Test {
    // drongo Bip322Test taproot vector: key L3VFeEujGtevx9w18HD1fhRbCH67Az2dpCymeRE1SoPK6XQtaN2k.
    private val taprootAddress = "bc1ppv609nr0vr25u07u95waq5lucwfm6tde4nydujnu8npg4q75mr5sxq8lt3"
    private val taprootSignature = "smpAUHd69PrJQEv+oKTfZ8l+WROBHuy9HKrbFCJu7U1iK2iiEy1vMU5EfMtjc+VSHM7aU0SDbak5IUZRVno2P5mjSafAQ=="
    private val mainnet = Block.LivenetGenesisBlock.hash

    @Test
    fun messageHashMatchesBip322Vectors() {
        assertEquals("c90c269c4f8fcbe6880f72a721ddfbf1914268a794cbb21cfafee13770ae19f1", Bip322.messageHash("").toHex())
        assertEquals("f0eb03b1a75ac6d9847f55c624a99169b5dccba2a31f5b23bea77ba270de0a7a", Bip322.messageHash("Hello World").toHex())
    }

    @Test
    fun verifiesDrongoTaprootVector() {
        assertTrue(Bip322.verifySimple(taprootAddress, "Hello World", taprootSignature, mainnet))
        // The bare (unprefixed) base64 form must also be accepted, as in drongo.
        assertTrue(Bip322.verifySimple(taprootAddress, "Hello World", taprootSignature.removePrefix("smp"), mainnet))
    }

    @Test
    fun rejectsWrongMessageAddressAndTamperedSignature() {
        assertFalse(Bip322.verifySimple(taprootAddress, "Hello World!", taprootSignature, mainnet))
        // A different (valid) taproot address — the BIP-86 first receive address.
        assertFalse(
            Bip322.verifySimple(
                "bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr",
                "Hello World", taprootSignature, mainnet
            )
        )
        // Flip one character in the base64 payload.
        val tampered = taprootSignature.replaceRange(20..20, if (taprootSignature[20] == 'A') "B" else "A")
        assertFalse(Bip322.verifySimple(taprootAddress, "Hello World", tampered, mainnet))
        // Garbage inputs must return false, not throw.
        assertFalse(Bip322.verifySimple(taprootAddress, "Hello World", "not base64 !!!", mainnet))
        assertFalse(Bip322.verifySimple("invalid address", "Hello World", taprootSignature, mainnet))
    }

    @Test
    fun signsAndVerifiesP2wpkhOfficialVectors() {
        // Official BIP-322 vectors (also drongo's signMessageBip322 test).
        val (privKey, _) = PrivateKey.fromBase58("L3VFeEujGtevx9w18HD1fhRbCH67Az2dpCymeRE1SoPK6XQtaN2k", Base58.Prefix.SecretKey)
        val address = privKey.publicKey().p2wpkhAddress(mainnet)
        assertEquals("bc1q9vza2e8x573nczrlzms0wvx3gsqjx7vavgkx0l", address)

        // Verifying the official vector signatures pins the toSpend/toSign/sighash construction.
        // (Our own signatures are valid alternates — secp256k1 doesn't low-R grind like Core —
        // so they verify but don't byte-match the vectors.)
        assertTrue(
            Bip322.verifySimple(
                address, "",
                "smpAkcwRAIgM2gBAQqvZX15ZiysmKmQpDrG83avLIT492QBzLnQIxYCIBaTpOaD20qRlEylyxFSeEA2ba9YOixpX8z46TSDtS40ASECx/EgAxlkQpQ9hYjgGu6EBCPMVPwVIVJqO4XCsMvViHI=",
                mainnet
            )
        )
        assertTrue(
            Bip322.verifySimple(
                address, "Hello World",
                "smpAkcwRAIgZRfIY3p7/DoVTty6YZbWS71bc5Vct9p9Fia83eRmw2QCICK/ENGfwLtptFluMGs2KsqoNSk89pO7F29zJLUx9a/sASECx/EgAxlkQpQ9hYjgGu6EBCPMVPwVIVJqO4XCsMvViHI=",
                mainnet
            )
        )
        assertTrue(
            Bip322.verifySimple(address, "Hello World", Bip322.signSimple(address, "Hello World", privKey, mainnet), mainnet)
        )

        // drongo's verify vectors: an alternate-nonce signature must verify; cross-message must not.
        assertTrue(
            Bip322.verifySimple(
                address, "Hello World",
                "smpAkgwRQIhAOzyynlqt93lOKJr+wmmxIens//zPzl9tqIOua93wO6MAiBi5n5EyAcPScOjf1lAqIUIQtr3zKNeavYabHyR8eGhowEhAsfxIAMZZEKUPYWI4BruhAQjzFT8FSFSajuFwrDL1Yhy",
                mainnet
            )
        )
        assertFalse(
            Bip322.verifySimple(
                address, "",
                "AkcwRAIgZRfIY3p7/DoVTty6YZbWS71bc5Vct9p9Fia83eRmw2QCICK/ENGfwLtptFluMGs2KsqoNSk89pO7F29zJLUx9a/sASECx/EgAxlkQpQ9hYjgGu6EBCPMVPwVIVJqO4XCsMvViHI=",
                mainnet
            )
        )
    }

    @Test
    fun signsAndVerifiesBip86Taproot() {
        // A BIP-86 wallet key: the address program is the taptweaked key, signSimple applies the
        // same tweak when signing (matching drongo's getOutputKey path).
        val key = PrivateKey.fromHex("0303030303030303030303030303030303030303030303030303030303030304")
        val address = key.xOnlyPublicKey().p2trAddress(mainnet)
        val signature = Bip322.signSimple(address, "MetroVault", key, mainnet)
        assertTrue(Bip322.verifySimple(address, "MetroVault", signature, mainnet))
        assertFalse(Bip322.verifySimple(address, "metrovault", signature, mainnet))
    }
}
