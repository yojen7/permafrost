package com.gorunjinian.metrovault.bitcoin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.util.Base64
import kotlin.random.Random
import com.gorunjinian.vaultovich.Bitcoin as VBitcoin
import com.gorunjinian.vaultovich.Block as VBlock
import com.gorunjinian.vaultovich.Descriptor as VDescriptor
import com.gorunjinian.vaultovich.DeterministicWallet as VWallet
import com.gorunjinian.vaultovich.KeyPath as VKeyPath
import com.gorunjinian.vaultovich.MnemonicCode as VMnemonic
import com.gorunjinian.vaultovich.Psbt as VPsbt
import com.gorunjinian.vaultovich.SignPolicy as VSignPolicy
import com.gorunjinian.vaultovich.utils.Either as VEither
import fr.acinq.bitcoin.Bitcoin as KBitcoin
import fr.acinq.bitcoin.Block as KBlock
import fr.acinq.bitcoin.Descriptor as KDescriptor
import fr.acinq.bitcoin.DeterministicWallet as KWallet
import fr.acinq.bitcoin.KeyPath as KKeyPath
import fr.acinq.bitcoin.MnemonicCode as KMnemonic
import fr.acinq.bitcoin.psbt.ParseFailure as KParseFailure
import fr.acinq.bitcoin.psbt.Psbt as KPsbt
import fr.acinq.bitcoin.utils.Either as KEither

/**
 * vaultovich 0.3.1 and bitcoin-kmp 0.34.1 side by side, both on the classpath for this one
 * commit, on what Permafrost uses: BIP-39, BIP-32, PSBT reading, writing and signing (the KAT
 * kit's cases, every input), address encoding and the descriptor checksum. Equal except where a
 * test says otherwise; those are the known differences, and each says how the app meets it.
 * Removed with vaultovich.
 */
class VaultovichBitcoinKmpEquivalenceTest {

    private val random = Random(20261211)
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    @Test
    fun bip39IsTheSame() {
        assertEquals(VMnemonic.englishWordlist, KMnemonic.englishWordlist)
        val printable = (' '..'~').toList()
        for (size in listOf(16, 20, 24, 28, 32)) repeat(200) {
            val entropy = random.nextBytes(size)
            val words = VMnemonic.toMnemonics(entropy)
            assertEquals(words, KMnemonic.toMnemonics(entropy))
            // A passphrase of printable ASCII only: Permafrost takes no other (SeedTextRules)
            val passphrase = String(CharArray(random.nextInt(0, 24)) { printable.random(random) })
            assertArrayEquals(VMnemonic.toSeed(words, passphrase), KMnemonic.toSeed(words, passphrase))
            // A word changed or moved, a word dropped or added: both accept or refuse alike
            val changed = words.toMutableList().also { it[random.nextInt(it.size)] = KMnemonic.englishWordlist.random(random) }
            val variants = listOf(words, changed, words.shuffled(random), words.drop(1), words + words.first(), words.take(12))
            for (variant in variants) {
                assertEquals(
                    variant.joinToString(" "),
                    runCatching { VMnemonic.validate(variant) }.isSuccess,
                    runCatching { KMnemonic.validate(variant) }.isSuccess,
                )
            }
        }
    }

    @Test
    fun bip32IsTheSame() {
        for (wallet in KatKit.wallets) {
            val seed = VMnemonic.toSeed(wallet.mnemonic.split(" "), wallet.passphrase)
            val v = VWallet.generate(seed)
            val k = KWallet.generate(seed)
            assertEquals(v.encode(VWallet.xprv), k.encode(KWallet.xprv))
            for (path in listOf("m/84'/0'/0'", "m/84'/1'/0'", "m/84'/1'/0'/0/7", "m/84'/0'/0'/1/2147483647", "m/44'/0'/5'/1/3")) {
                val vk = v.derivePrivateKey(VKeyPath(path))
                val kk = k.derivePrivateKey(KKeyPath(path))
                assertEquals(path, vk.encode(VWallet.tprv), kk.encode(KWallet.tprv))
                assertEquals(path, vk.extendedPublicKey.encode(VWallet.xpub), kk.extendedPublicKey.encode(KWallet.xpub))
                assertEquals(path, vk.extendedPublicKey.encode(VWallet.vpub), kk.extendedPublicKey.encode(KWallet.vpub))
            }
            // Public derivation of the receive and change branches, as the address list does
            val vAccount = v.derivePrivateKey(VKeyPath("m/84'/0'/0'")).extendedPublicKey
            val kAccount = k.derivePrivateKey(KKeyPath("m/84'/0'/0'")).extendedPublicKey
            for (branch in 0L..1L) for (index in listOf(0L, 5L, 2147483647L)) {
                val vp = vAccount.derivePublicKey(branch).derivePublicKey(index)
                val kp = kAccount.derivePublicKey(branch).derivePublicKey(index)
                assertEquals("$branch/$index", vp.publicKey.toHex(), kp.publicKey.toHex())
            }
        }
    }

    /** Each case read and written back, then signed input by input with the key it names, in both libraries. */
    @Test
    fun theKatCasesReadWriteAndSignTheSame() {
        for (case in KatKit.cases) {
            val wallet = KatKit.wallet(case.wallet)
            val seed = VMnemonic.toSeed(wallet.mnemonic.split(" "), wallet.passphrase)
            val bytes = Base64.getDecoder().decode(case.unsignedPsbt)
            var v = (VPsbt.read(bytes) as VEither.Right).value
            var k = (KPsbt.read(bytes) as KEither.Right).value
            assertArrayEquals(case.id, bytes, VPsbt.write(v).toByteArray())
            assertArrayEquals(case.id, bytes, KPsbt.write(k).toByteArray())
            val vMaster = VWallet.generate(seed)
            val kMaster = KWallet.generate(seed)
            for (index in k.inputs.indices) {
                val path = k.inputs[index].derivationPaths.values.single().keyPath.toString()
                // vaultovich's permissive policy, to compare the signing itself: kat-03 to kat-05 carry
                // no previous transactions, which its default policy (and Permafrost) refuses
                v = (v.sign(vMaster.derivePrivateKey(VKeyPath(path)).privateKey, index, VSignPolicy.Permissive) as VEither.Right).value.psbt
                k = (k.sign(kMaster.derivePrivateKey(KKeyPath(path)).privateKey, index) as KEither.Right).value.psbt
                assertEquals("${case.id} input $index", hex(VPsbt.write(v).toByteArray()), hex(KPsbt.write(k).toByteArray()))
            }
            case.signedPsbt?.let { assertEquals(case.id, it, Base64.getEncoder().encodeToString(KPsbt.write(k).toByteArray())) }
        }
    }

    @Test
    fun psbtVersionTwoAndAnExplicitVersionZeroAreWhereTheyDiffer() {
        // Known difference: bitcoin-kmp reads PSBT version 0 only (BIP-370's version 2 is not
        // carried; Sparrow writes version 0). The app then refuses the PSBT as unreadable.
        val v0 = (VPsbt.read(Base64.getDecoder().decode(KatKit.case("kat-06").unsignedPsbt)) as VEither.Right).value
        val v2 = VPsbt.write(v0.copy(global = v0.global.copy(version = 2))).toByteArray()
        assertEquals(2L, (VPsbt.read(v2) as VEither.Right).value.global.version)
        assertEquals(KEither.Left(KParseFailure.UnsupportedPsbtVersion(2)), KPsbt.read(v2))
        // Known difference: a version 0 PSBT that states PSBT_GLOBAL_VERSION = 0, which BIP-174 and
        // Sparrow leave out, loses that entry when bitcoin-kmp writes it back
        val explicit = VPsbt.write(v0.copy(global = v0.global.copy(explicitVersion = true))).toByteArray()
        assertArrayEquals(explicit, VPsbt.write((VPsbt.read(explicit) as VEither.Right).value).toByteArray())
        val kWritten = KPsbt.write((KPsbt.read(explicit) as KEither.Right).value).toByteArray()
        assertArrayEquals(Base64.getDecoder().decode(KatKit.case("kat-06").unsignedPsbt), kWritten)
    }

    @Test
    fun addressesAreTheSameButForNonMinimalPushes() {
        val chains = listOf(VBlock.LivenetGenesisBlock.hash to KBlock.LivenetGenesisBlock.hash, VBlock.Testnet4GenesisBlock.hash to KBlock.Testnet4GenesisBlock.hash)
        fun v(chain: Int, script: ByteArray) = (VBitcoin.addressFromPublicKeyScript(chains[chain].first, script) as? VEither.Right)?.value
        fun k(chain: Int, script: ByteArray) = (KBitcoin.addressFromPublicKeyScript(chains[chain].second, script) as? KEither.Right)?.value
        val templates = mutableListOf<ByteArray>()
        repeat(50) {
            val h20 = random.nextBytes(20)
            val h32 = random.nextBytes(32)
            templates += byteArrayOf(0x76, 0xa9.toByte(), 20) + h20 + byteArrayOf(0x88.toByte(), 0xac.toByte()) // P2PKH
            templates += byteArrayOf(0xa9.toByte(), 20) + h20 + byteArrayOf(0x87.toByte()) // P2SH
            templates += byteArrayOf(0, 20) + h20 // P2WPKH
            templates += byteArrayOf(0, 32) + h32 // P2WSH
            for (version in 1..16) {
                val length = random.nextInt(2, 41)
                templates += byteArrayOf((0x50 + version).toByte(), length.toByte()) + random.nextBytes(length)
            }
        }
        for (script in templates) for (chain in 0..1) {
            assertEquals(hex(script), v(chain, script), k(chain, script))
            assertNotEquals(null, k(chain, script))
        }
        // Known difference (bitcoin-kmp #211): the same templates with OP_PUSHDATA1 for the push.
        // vaultovich names the address they look like; bitcoin-kmp names none. The app keeps
        // refusing these look-alikes (OutputScripts.isLookalike) by their shape, not by the library.
        for (script in templates) {
            val pushAt = if (script[0] == 0x76.toByte()) 2 else 1
            val nonMinimal = script.copyOfRange(0, pushAt) + byteArrayOf(0x4c) + script.copyOfRange(pushAt, script.size)
            assertEquals(hex(nonMinimal), v(0, script), v(0, nonMinimal))
            assertEquals(hex(nonMinimal), null, k(0, nonMinimal))
        }
    }

    @Test
    fun theDescriptorChecksumIsTheSame() {
        val charset = "0123456789()[],'/*abcdefgh@:\$%{}IJKLMNOPQRSTUVWXYZ&+-.;<=>?!^_|~ijklmnopqrstuvwxyzABCDEFGH`#\"\\ "
        repeat(500) {
            val text = String(CharArray(random.nextInt(1, 200)) { charset.random(random) })
            assertEquals(text, VDescriptor.checksum(text), KDescriptor.checksum(text))
        }
        for (wallet in KatKit.wallets) for (network in listOf(wallet.mainnet, wallet.testnet)) {
            val body = network.descriptor.substringBefore('#')
            assertEquals(network.descriptor.substringAfter('#'), KDescriptor.checksum(body))
            assertEquals(VDescriptor.checksum(body), KDescriptor.checksum(body))
        }
    }
}
