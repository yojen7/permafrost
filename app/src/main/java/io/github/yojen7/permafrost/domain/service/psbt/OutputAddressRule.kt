package io.github.yojen7.permafrost.domain.service.psbt

import io.github.yojen7.permafrost.data.model.OutputSigningRefusal
import io.github.yojen7.permafrost.domain.service.bitcoin.OutputScripts
import io.github.yojen7.permafrost.btc.Block
import io.github.yojen7.permafrost.btc.ByteVector

/**
 * Every output of a transaction Permafrost signs pays an address whose owner can protect the
 * coins: one of the five address types (P2PKH, P2SH, P2WPKH, P2WSH, and P2TR with exactly a 32-byte
 * program), recognized by its exact bytes ([OutputScripts.addressTypeOf]). A transaction with any
 * other output is refused whole by the signing gate ([SigningGate]), which the review asks before
 * it offers Sign and the signer again before it signs.
 *
 * Such a transaction can be valid, and that is the danger: 23.2 BTC was once sent to five version 1
 * witness programs of 20 bytes, which read as `bc1p…` addresses. No rule protects a version 1
 * program that is not 32 bytes long, and a miner took the coins.
 */
internal object OutputAddressRule {

    /**
     * Why output [index], which pays [script], stops signing, or null when [script] is one of the
     * five address types. In this order:
     * 1. a witness program of version 1 that is not 32 bytes long: anyone can spend it;
     * 2. a witness program of version 2 to 16, of any length: anyone can spend it;
     * 3. a witness program of version 0 that is not 20 or 32 bytes long: no one can spend it;
     * 4. a script with the shape of an address's but other bytes ([OutputScripts.nominalAddressOf]);
     * 5. a script that starts with `OP_RETURN`, whatever its amount;
     * 6. any other script: `OP_TRUE`, bare multisig, a bare public key (P2PK), and the rest.
     */
    fun refusal(index: Int, script: ByteVector): OutputSigningRefusal? {
        if (OutputScripts.addressTypeOf(script) != null) return null
        OutputScripts.witnessProgram(script)?.let { (version, program) ->
            return when (version) {
                0 -> OutputSigningRefusal.SegwitWrongLength(index, program.size)
                1 -> OutputSigningRefusal.TaprootWrongLength(index, program.size)
                else -> OutputSigningRefusal.FutureSegwitVersion(index, version)
            }
        }
        return when {
            // The same answer on every network: only the address's text differs
            OutputScripts.nominalAddressOf(script, Block.LivenetGenesisBlock.hash) != null -> OutputSigningRefusal.AddressLookalike(index)
            script.size() > 0 && script[0] == OP_RETURN -> OutputSigningRefusal.DataOutput(index)
            else -> OutputSigningRefusal.NoAddress(index)
        }
    }

    private const val OP_RETURN: Byte = 0x6a
}
