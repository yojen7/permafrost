// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md
package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.Bitcoin.computeP2WpkhAddress
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals

class DeriveWalletKeysTestsCommon {
    private val mnemonics = "gun please vital unable phone catalog explain raise erosion zoo truly exist"
    private val seed = io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(mnemonics, "")
    private val master = DeterministicWallet.generate(seed)

    @Test
    fun `restore BIP84 wallet`() {
        val account = master.derivePrivateKey(KeyPath("m/84'/1'/0'"))
        // some wallets will use tpub instead of upub
        val xpub = account.extendedPublicKey.encode(DeterministicWallet.vpub)
        assertEquals(xpub, "vpub5YmxxDXhaEfLoqxn8xJExGMSQepxRbJDFqyc9FpDKyW8z966eDsgqbTHnJCvc698MhN3FDRt49DuPBgdRufopecaeyffJCUKXRKHoNn7BhX")
        assertEquals(
            deriveAddresses(xpub),
            listOf(
                "tb1ql63el50rtln6n4kxa76jrhuts3kxmk9wtz6hp0",
                "tb1qa2hyhca4y07xqcl9r9m63rtv4hgdh063hldn6r",
                "tb1q0lywyl3cdkuw29yuh6w0frqh4hnxdj0m4e78eq",
                "tb1q4dg72vn06mrjh3yyzpkws3w2z0whrys8g2a997",
                "tb1qx4g3glhflr42clkkla9ty0vmfcmme9a426mrc2"
            )
        )
    }

    companion object {
        /** The first five receive addresses of a BIP-84 account [xpub] (a vpub or zpub). */
        fun deriveAddresses(xpub: String): List<String> {
            val (prefix, account) = decodeExtendedPublicKey(xpub)
            val chain = when (prefix) {
                DeterministicWallet.vpub -> Block.Testnet4GenesisBlock.hash
                DeterministicWallet.zpub -> Block.LivenetGenesisBlock.hash
                else -> error("invalid prefix $prefix")
            }
            return (0L..4L).map { computeP2WpkhAddress(account.derivePublicKey(listOf(0L, it)).publicKey, chain) }
        }
    }
}
