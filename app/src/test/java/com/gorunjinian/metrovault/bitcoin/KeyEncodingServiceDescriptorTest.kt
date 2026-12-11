package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.domain.service.bitcoin.KeyEncodingService
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils
import com.gorunjinian.vaultovich.Descriptor
import com.gorunjinian.vaultovich.DeterministicWallet
import com.gorunjinian.vaultovich.KeyPath
import com.gorunjinian.vaultovich.MnemonicCode
import com.gorunjinian.vaultovich.ScriptType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The descriptor exports on top of vaultovich 0.2.0: the multisig export is a BIP-380 key
 * expression (the library no longer emits the invalid `wsh([fp/...]xpub/0/…)` form). Permafrost
 * exports public keys only.
 */
class KeyEncodingServiceDescriptorTest {

    private val seed = MnemonicCode.toSeed(
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
        ""
    )
    private val master = DeterministicWallet.generate(seed)
    private val fingerprint = Descriptor.formatFingerprint(BitcoinUtils.computeFingerprintLong(master.publicKey))
    private val service = KeyEncodingService()

    @Test
    fun bip48ExportIsTheOriginQualifiedAccountKey() {
        val expr = service.getBip48KeyExpressionForAccount(
            fingerprint, master, 0, DerivationPaths.Bip48ScriptType.P2WSH, isTestnet = true
        )

        val accountKey = master.derivePrivateKey(KeyPath("m/48'/1'/0'/2'")).extendedPublicKey
        assertEquals("[$fingerprint/48h/1h/0h/2h]${accountKey.encode(DeterministicWallet.tpub)}", expr)
        assertFalse("a key expression carries no wsh() wrapper", expr.startsWith("wsh("))
    }

    @Test
    fun bip48WrappedExportIsTheOriginQualifiedAccountKey() {
        val pub = service.getBip48KeyExpressionForAccount(
            fingerprint, master, 3, DerivationPaths.Bip48ScriptType.P2SH_P2WSH, isTestnet = true
        )

        val account = master.derivePrivateKey(KeyPath("m/48'/1'/3'/1'"))
        assertEquals("[$fingerprint/48h/1h/3h/1h]${account.extendedPublicKey.encode(DeterministicWallet.tpub)}", pub)
    }

    @Test
    fun singleSigDescriptorsCarryTheAccountPublicKey() {
        val accountPaths = mapOf(
            ScriptType.P2PKH to "m/44'/1'/0'",
            ScriptType.P2SH_P2WPKH to "m/49'/1'/0'",
            ScriptType.P2WPKH to "m/84'/1'/0'",
        )
        for ((scriptType, path) in accountPaths) {
            val account = master.derivePrivateKey(KeyPath(path))
            val tpub = account.extendedPublicKey.encode(DeterministicWallet.tpub)

            val pubDesc = service.getWalletDescriptor(fingerprint, path, account.extendedPublicKey, scriptType, isTestnet = true)

            val body = pubDesc.substringBeforeLast('#')
            assertTrue("$scriptType: descriptor should carry the tpub", body.contains(tpub))
            assertFalse("$scriptType: descriptor carries no private key", body.contains("prv"))
            assertEquals("$scriptType: checksum", Descriptor.checksum(body), pubDesc.substringAfterLast('#'))
        }
    }

    @Test
    fun noPrivateKeyEncoderIsLeft() {
        // The xprv, spending-descriptor, root-key and WIF exports are gone; nothing here may
        // bring one back by name
        val names = KeyEncodingService::class.java.declaredMethods.map { it.name }
        val privateOnes = names.filter { name ->
            listOf("priv", "prv", "rootkey", "wif", "secret").any { name.lowercase().contains(it) }
        }
        assertTrue("private-key encoders: $privateOnes", privateOnes.isEmpty())
    }
}
