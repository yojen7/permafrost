package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.btc.Bech32
import io.github.yojen7.permafrost.btc.Bitcoin
import io.github.yojen7.permafrost.btc.Block
import io.github.yojen7.permafrost.btc.BlockHash
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.OP_PUSHDATA
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.byteVector
import io.github.yojen7.permafrost.btc.utils.Either

/**
 * Output scripts and their addresses. Only the five address types whose owner can protect the coins
 * have one, and only when the script is, byte for byte, that address's own script.
 *
 * A script's nominal address is picked by its shape ([nominalAddressOf]), whatever opcode pushes its
 * hash or key: `OP_0 OP_PUSHDATA1 0x14 <20 bytes>` gets the `bc1q…` address of `OP_0 0x14 <20 bytes>`,
 * although it is no witness program and anyone can spend it. That is the address such a script
 * passes for, never the one shown.
 */
internal object OutputScripts {

    enum class AddressType { P2PKH, P2SH, P2WPKH, P2WSH, P2TR }

    /** By exact bytes, each push the direct one; a template written with a longer push is none. */
    fun addressTypeOf(script: ByteVector): AddressType? {
        val bytes = script.toByteArray()
        fun at(index: Int) = bytes[index].toInt() and 0xff
        return when {
            bytes.size == 25 && at(0) == 0x76 && at(1) == 0xa9 && at(2) == 0x14 && at(23) == 0x88 && at(24) == 0xac -> AddressType.P2PKH
            bytes.size == 23 && at(0) == 0xa9 && at(1) == 0x14 && at(22) == 0x87 -> AddressType.P2SH
            bytes.size == 22 && at(0) == 0x00 && at(1) == 0x14 -> AddressType.P2WPKH
            bytes.size == 34 && at(0) == 0x00 && at(1) == 0x20 -> AddressType.P2WSH
            bytes.size == 34 && at(0) == 0x51 && at(1) == 0x20 -> AddressType.P2TR
            else -> null
        }
    }

    /**
     * The address whose output script is exactly [script], for the five types only: other witness
     * programs have a BIP-173/BIP-350 encoding, but the review must not show as an address what no
     * owner can protect.
     */
    fun addressOf(script: ByteVector, chainHash: BlockHash): String? {
        if (addressTypeOf(script) == null) return null
        val (version, program) = witnessProgram(script)
            ?: return nominalAddressOf(script, chainHash)?.takeIf { scriptOf(it, chainHash) == script }
        return Bech32.encodeWitnessAddress(Bech32.hrp(chainHash), version.toByte(), program)
    }

    /**
     * A witness program as BIP-141 defines one: `OP_0` or `OP_1`..`OP_16`, then one direct push of 2
     * to 40 bytes, and nothing else; not `OP_PUSHDATA1`, a trailing byte or `OP_1NEGATE`.
     */
    fun witnessProgram(script: ByteVector): Pair<Int, ByteArray>? {
        val bytes = script.toByteArray()
        if (bytes.size !in 4..42 || (bytes[1].toInt() and 0xff) != bytes.size - 2) return null
        val version = when (val op = bytes[0].toInt() and 0xff) {
            0x00 -> 0
            in 0x51..0x60 -> op - 0x50
            else -> return null
        }
        return version to bytes.copyOfRange(2, bytes.size)
    }

    /**
     * bitcoin-kmp names a template only when its pushes are minimal, so each push is rewritten
     * minimally first. Only [addressOf]'s answer may be shown as the script's address.
     */
    fun nominalAddressOf(script: ByteVector, chainHash: BlockHash): String? = try {
        val minimalPushes = Script.parse(script).map { if (it is OP_PUSHDATA) OP_PUSHDATA(it.data) else it }
        (Bitcoin.addressFromPublicKeyScript(chainHash, minimalPushes) as? Either.Right)?.value
    } catch (_: Exception) {
        null
    }

    /**
     * Whether [script] would pass for an address but has none: a witness program of another version
     * or length (anyone can spend it, or no one can), or a template with a longer push. A witness
     * program pushed that way is none, so anyone can spend it; a P2SH one is a bare hash lock, open to
     * anyone who knows the redeem script; a P2PKH one needs the key, but its owner's wallet never sees
     * it. The same on every network.
     */
    fun isLookalike(script: ByteVector): Boolean {
        val chainHash = Block.LivenetGenesisBlock.hash
        if (addressOf(script, chainHash) != null) return false
        return witnessProgram(script) != null || nominalAddressOf(script, chainHash) != null
    }

    /**
     * Null when [address] isn't valid on [chainHash]. Base58 is case-sensitive; bech32 is read in either
     * case but not mixed, for every version and program length BIP-173 and BIP-350 allow.
     */
    fun scriptOf(address: String, chainHash: BlockHash): ByteVector? =
        (Bitcoin.addressToPublicKeyScript(chainHash, address) as? Either.Right)?.value
            ?.let { Script.write(it).byteVector() }
}
