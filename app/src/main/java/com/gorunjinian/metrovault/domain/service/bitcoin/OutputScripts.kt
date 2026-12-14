package com.gorunjinian.metrovault.domain.service.bitcoin

import fr.acinq.bitcoin.Bech32
import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.Block
import fr.acinq.bitcoin.BlockHash
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.OP_PUSHDATA
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.byteVector
import fr.acinq.bitcoin.utils.Either

/**
 * Output scripts and the addresses that stand for them, matched by script bytes.
 *
 * Only five kinds of script have an address here ([AddressType], [addressTypeOf]): the ones whose
 * owner can protect the coins. Each is recognized by its exact bytes, so a script has an address
 * only when it is, byte for byte, that address's own script.
 *
 * A script's nominal address is picked by its shape ([nominalAddressOf]): a standard template,
 * whatever opcode pushes its hash or key. So `OP_0 OP_PUSHDATA1 0x14 <20 bytes>` gets the same
 * `bc1q…` address as the P2WPKH script `OP_0 0x14 <20 bytes>`, although it is not a witness program
 * and anyone can spend it; P2PKH, P2SH, P2WSH and P2TR scripts written with a longer push than
 * needed are named the same way. That is the address such a script passes for, never the one shown.
 *
 * vaultovich named scripts by their shape itself. bitcoin-kmp names a template only when its
 * pushes are minimal (since 0.34.0, ACINQ/bitcoin-kmp#211), so the shape is read here: the
 * look-alikes ([isLookalike]) are found as they were.
 */
internal object OutputScripts {

    /** The address types Permafrost pays, and shows as an address: no other script has one. */
    enum class AddressType { P2PKH, P2SH, P2WPKH, P2WSH, P2TR }

    /**
     * Which of the five address types [script] is, decided by its bytes alone, or null when it is
     * none of them:
     * - P2PKH: `OP_DUP OP_HASH160 <20 bytes> OP_EQUALVERIFY OP_CHECKSIG` (`76 a9 14 … 88 ac`);
     * - P2SH: `OP_HASH160 <20 bytes> OP_EQUAL` (`a9 14 … 87`);
     * - P2WPKH: `OP_0 <20 bytes>` (`00 14 …`);
     * - P2WSH: `OP_0 <32 bytes>` (`00 20 …`);
     * - P2TR: `OP_1 <32 bytes>` (`51 20 …`), a version 1 witness program of exactly 32 bytes.
     *
     * Each push is the direct one, so the script's length is fixed. Anything else is no address: a
     * version 1 program of another length and every program of version 2 to 16 (no soft fork
     * gives them rules, so anyone can spend them), a version 0 program that is not 20 or 32 bytes
     * long (no one can), a template written with a longer push, and every bare script.
     */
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
     * The address of [script] on [chainHash]: the one whose output script is exactly these bytes,
     * or null when there is none. Only a script of one of the five address types ([addressTypeOf])
     * has one. A witness program of any other version or length has a BIP-173/BIP-350 encoding,
     * but it is never given here: the review must not show as an address what no owner can protect.
     */
    fun addressOf(script: ByteVector, chainHash: BlockHash): String? {
        if (addressTypeOf(script) == null) return null
        val (version, program) = witnessProgram(script)
            ?: return nominalAddressOf(script, chainHash)?.takeIf { scriptOf(it, chainHash) == script }
        return runCatching { Bech32.encodeWitnessAddress(Bech32.hrp(chainHash), version.toByte(), program) }.getOrNull()
    }

    /**
     * The version and program of [script] when its bytes are a witness program as BIP-141 defines
     * one: `OP_0` or `OP_1`..`OP_16`, then a single direct push of 2 to 40 bytes, and nothing else.
     * Null for any other script, such as the same program pushed with `OP_PUSHDATA1`, followed by
     * another byte, or with `OP_1NEGATE` for its version.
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
     * The address [script] looks like, picked by the script's shape (see [OutputScripts]):
     * bitcoin-kmp's address for the script with each push written minimally, so a template pushed
     * with a longer opcode than needed is named too. Null when there is none. Only [addressOf]'s
     * answer may be shown as the script's address.
     */
    fun nominalAddressOf(script: ByteVector, chainHash: BlockHash): String? = runCatching {
        val minimalPushes = Script.parse(script).map { if (it is OP_PUSHDATA) OP_PUSHDATA(it.data) else it }
        (Bitcoin.addressFromPublicKeyScript(chainHash, minimalPushes) as? Either.Right)?.value
    }.getOrNull()

    /**
     * Whether [script] would pass for an address but has none ([addressOf]): it is a witness
     * program ([witnessProgram]) that is not P2WPKH, P2WSH or P2TR, or it has a nominal address
     * ([nominalAddressOf]). The first has a bech32 encoding that reads like an address: of version
     * 1 and not 32 bytes long, or of version 2 to 16, anyone can spend it; of version 0 and not 20
     * or 32 bytes long, no one can (BIP-141). The second is a standard template written with a
     * longer push than needed, and so not that template: a witness program written that way is no
     * witness program, and anyone can spend it; a P2SH one is a bare hash lock, spendable by
     * anyone who knows the redeem script; a P2PKH one still needs the key, but its owner's wallet
     * never sees it. The answer is the same on every network.
     */
    fun isLookalike(script: ByteVector): Boolean {
        val chainHash = Block.LivenetGenesisBlock.hash
        if (addressOf(script, chainHash) != null) return false
        return witnessProgram(script) != null || nominalAddressOf(script, chainHash) != null
    }

    /**
     * The output script [address] pays on [chainHash], or null when it is not a valid address
     * there. Base58 is case-sensitive, so a Base58 string that differs from an address only in
     * case is another address, or none; bech32 is read in either case, but not in mixed case. A
     * segwit address is read for every version and program length BIP-173 and BIP-350 allow; the
     * fallback below reads any the library doesn't (vaultovich read 20- and 32-byte programs only,
     * bitcoin-kmp reads them all).
     */
    fun scriptOf(address: String, chainHash: BlockHash): ByteVector? = runCatching {
        (Bitcoin.addressToPublicKeyScript(chainHash, address) as? Either.Right)?.value
            ?.let { Script.write(it).byteVector() }
    }.getOrNull() ?: witnessScriptOf(address, chainHash)

    private fun witnessScriptOf(address: String, chainHash: BlockHash): ByteVector? = runCatching {
        // Checks the checksum (bech32 for version 0, bech32m above), the version and the length
        val (hrp, version, program) = Bech32.decodeWitnessAddress(address)
        if (hrp != Bech32.hrp(chainHash)) return null
        val versionOp = if (version == 0.toByte()) 0x00 else 0x50 + version
        (byteArrayOf(versionOp.toByte(), program.size.toByte()) + program).byteVector()
    }.getOrNull()
}
