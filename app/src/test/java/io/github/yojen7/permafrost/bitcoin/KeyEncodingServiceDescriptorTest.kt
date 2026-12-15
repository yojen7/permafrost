package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.domain.service.bitcoin.KeyEncodingService
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.domain.bitcoin.carried.Descriptors
import io.github.yojen7.permafrost.btc.Descriptor
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one export, the account's public descriptor in multipath form, on top of bitcoin-kmp.
 * Permafrost exports public keys only.
 */
class KeyEncodingServiceDescriptorTest {

    private val seed = io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
        ""
    )
    private val master = DeterministicWallet.generate(seed)
    private val fingerprint = Descriptors.formatFingerprint(BitcoinUtils.computeFingerprintLong(master.publicKey))
    private val service = KeyEncodingService()

    @Test
    fun theSparrowExportIsAMultipathWpkhDescriptorOfTheAccountKey() {
        // What Sparrow's Jade pane reads: wpkh() around the origin-qualified account xpub, both
        // branches as <0;1>/*, and the BIP-380 checksum
        val account = master.derivePrivateKey(KeyPath("m/84'/0'/0'"))
        val xpub = account.extendedPublicKey.encode(DeterministicWallet.xpub)

        val descriptor = service.getWalletDescriptor(fingerprint, "m/84'/0'/0'", account.extendedPublicKey, ScriptType.P2WPKH)

        val body = "wpkh([$fingerprint/84h/0h/0h]$xpub/<0;1>/*)"
        assertEquals("73c5da0a", fingerprint)
        assertEquals("$body#${Descriptor.checksum(body)}", descriptor)
    }

    @Test
    fun singleSigDescriptorsCarryTheAccountPublicKey() {
        val accountPaths = mapOf(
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
