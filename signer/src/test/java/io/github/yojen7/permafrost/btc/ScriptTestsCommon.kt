// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.signer.internal.OutputScripts
import io.github.yojen7.permafrost.vendortest.kotlintest.*

class ScriptTestsCommon {
    private val priv = PrivateKey.fromHex("0101010101010101010101010101010101010101010101010101010101010101")
    private val pub = priv.publicKey()

    @Test
    fun p2pkh() {
        val script = Script.pay2pkh(pub)
        assertEquals("76a91479b000887626b294a914501a4cd226b58b23598388ac", Hex.encode(Script.write(script)))
        assertTrue(Script.isPay2pkh(script))
        assertFalse(Script.isPay2sh(script) || Script.isPay2wpkh(script) || Script.isPay2wsh(script))
        assertEquals("1C6Rc3w25VHud3dLDamutaqfKWqhrLRTaD", Bitcoin.addressFromPublicKeyScript(Block.LivenetGenesisBlock.hash, script).right)
    }

    @Test
    fun p2sh() {
        val script = Script.pay2sh(Script.pay2pkh(pub))
        assertEquals("a914832e012d4cd5f23df82efd34e473345a2f8aa4fb87", Hex.encode(Script.write(script)))
        assertTrue(Script.isPay2sh(script))
        assertFalse(Script.isPay2pkh(script) || Script.isPay2wpkh(script) || Script.isPay2wsh(script))
        assertEquals("3DedZ8SErqfunkjqnv8Pta1MKgEuHi22W5", Bitcoin.addressFromPublicKeyScript(Block.LivenetGenesisBlock.hash, script).right)
    }

    @Test
    fun p2wpkh() {
        val script = Script.pay2wpkh(pub)
        assertEquals("001479b000887626b294a914501a4cd226b58b235983", Hex.encode(Script.write(script)))
        assertTrue(Script.isPay2wpkh(script))
        assertFalse(Script.isPay2sh(script) || Script.isPay2pkh(script) || Script.isPay2wsh(script))
        assertEquals("bc1q0xcqpzrky6eff2g52qdye53xkk9jxkvrh6yhyw", Bitcoin.addressFromPublicKeyScript(Block.LivenetGenesisBlock.hash, script).right)
    }

    @Test
    fun p2wsh() {
        val script = Script.pay2wsh(Script.pay2pkh(pub))
        assertEquals("00206f1b349d7fed5240ad719948529e8b06abf038438f9b523820489375af513a3f", Hex.encode(Script.write(script)))
        assertTrue(Script.isPay2wsh(script))
        assertFalse(Script.isPay2sh(script) || Script.isPay2wpkh(script) || Script.isPay2pkh(script))
        assertEquals("bc1qdudnf8tla4fyptt3n9y9985tq64lqwzr37d4ywpqfzfhtt638glsqaednx", Bitcoin.addressFromPublicKeyScript(Block.LivenetGenesisBlock.hash, script).right)
    }

    @Test
    fun `future segwit versions`() {
        val script = Script.parse("512079be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798")
        assertEquals("512079be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798", Hex.encode(Script.write(script)))
        assertTrue(Script.isNativeWitnessScript(script))
        assertFalse(Script.isPay2sh(script) || Script.isPay2wsh(script) || Script.isPay2wpkh(script) || Script.isPay2pkh(script))
        assertEquals("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0", Bitcoin.addressFromPublicKeyScript(Block.LivenetGenesisBlock.hash, script).right)
    }

    @Test
    fun `script type checks on raw bytes`() {
        // Byte-level checks match the exact canonical encoding (like Bitcoin Core), and never throw.
        val p2pkh = Script.write(Script.pay2pkh(pub))
        val p2sh = Script.write(Script.pay2sh(Script.pay2pkh(pub)))
        val p2wpkh = Script.write(Script.pay2wpkh(pub))
        val p2wsh = Script.write(Script.pay2wsh(Script.pay2pkh(pub)))

        // Same script, with the push at pushIndex encoded with OP_PUSHDATA1.
        fun nonCanonical(script: ByteArray, pushIndex: Int = 1): ByteArray =
            script.copyOfRange(0, pushIndex) + OP_PUSHDATA1.code.toByte() + script.copyOfRange(pushIndex, script.size)

        // Truncated in the middle of the push at pushIndex: cannot be parsed.
        fun truncated(script: ByteArray, pushIndex: Int = 1): ByteArray = script.copyOfRange(0, pushIndex + 2)

        assertTrue(Script.isPay2pkh(p2pkh))
        assertFalse(Script.isPay2pkh(nonCanonical(p2pkh, pushIndex = 2)))
        assertFalse(Script.isPay2pkh(truncated(p2pkh, pushIndex = 2)))
        assertFalse(Script.isPay2pkh(p2pkh + 0x61.toByte()))
        assertFalse(Script.isPay2pkh(ByteArray(0)))

        assertTrue(Script.isPay2sh(p2sh))
        assertFalse(Script.isPay2sh(nonCanonical(p2sh)))
        assertFalse(Script.isPay2sh(truncated(p2sh)))
        assertFalse(Script.isPay2sh(p2sh + 0x61.toByte()))
        assertFalse(Script.isPay2sh(ByteArray(0)))

        assertTrue(Script.isPay2wpkh(p2wpkh))
        assertFalse(Script.isPay2wpkh(nonCanonical(p2wpkh)))
        assertFalse(Script.isPay2wpkh(truncated(p2wpkh)))
        assertFalse(Script.isPay2wpkh(p2wpkh + 0x61.toByte()))
        assertFalse(Script.isPay2wpkh(ByteArray(0)))

        assertTrue(Script.isPay2wsh(p2wsh))
        assertFalse(Script.isPay2wsh(nonCanonical(p2wsh)))
        assertFalse(Script.isPay2wsh(truncated(p2wsh)))
        assertFalse(Script.isPay2wsh(p2wsh + 0x61.toByte()))
        assertFalse(Script.isPay2wsh(ByteArray(0)))



        // reject non-canonical pushes.
        assertFalse(Script.isPay2pkh(Script.parse(nonCanonical(p2pkh, pushIndex = 2))))
        assertFalse(Script.isPay2sh(Script.parse(nonCanonical(p2sh))))
        assertFalse(Script.isPay2wpkh(Script.parse(nonCanonical(p2wpkh))))
        assertFalse(Script.isPay2wsh(Script.parse(nonCanonical(p2wsh))))
    }

    @Test
    fun `every opcode that pushes no data writes back as the byte it was read from`() {
        (0x4f..0xff).forEach { code ->
            val bytes = byteArrayOf(code.toByte())
            val script = Script.parse(bytes)
            assertEquals(code, script.single().code)
            assertContentEquals(bytes, Script.write(script))
        }
    }

    @Test
    fun `Do not throw on malformed or unusual scripts`()  {
        listOf("bb", "fe", "1400", "4c", "4d01", "6a04deadbeef", "").forEach {
            val script = Hex.decode(it)
            assertFalse(Script.isNativeWitnessScript(script.byteVector()), it)
            assertNull(OutputScripts.nominalAddressOf(script.byteVector(), Block.LivenetGenesisBlock.hash), it)
        }
    }
}