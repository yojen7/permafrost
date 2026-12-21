package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.btc.Block
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.XonlyPublicKey

/**
 * Every output of a transaction Permafrost signs pays an address whose owner can protect the coins:
 * one of the five address types, by its exact bytes ([OutputScripts.addressTypeOf]). Any other output
 * refuses the transaction whole. Such a transaction can be valid, and that is the danger: 23.2 BTC was
 * once sent to 20-byte version 1 programs, which read as `bc1p…`, and a miner took the coins.
 */
internal object OutputAddressRule {

    /**
     * Why output [index] stops signing, or null for one of the five address types. In this order:
     * 1. a P2TR output whose 32 bytes are not a public key (BIP-341's x-only key): no one can spend it;
     * 2. a witness program of version 1 that is not 32 bytes long: anyone can spend it;
     * 3. a witness program of version 2 to 16, of any length: anyone can spend it;
     * 4. a witness program of version 0 that is not 20 or 32 bytes long: no one can spend it;
     * 5. a script with the shape of an address's but other bytes ([OutputScripts.nominalAddressOf]);
     * 6. a script that starts with `OP_RETURN`, whatever its amount;
     * 7. any other script: `OP_TRUE`, bare multisig, a bare public key (P2PK), and the rest.
     */
    fun refusal(index: Int, script: ByteVector): OutputSigningRefusal? {
        when (OutputScripts.addressTypeOf(script)) {
            null -> {}
            // Its address is valid all the same: only the 32 bytes show that no key can spend it
            OutputScripts.AddressType.P2TR ->
                return if (isTaprootKey(script)) null else OutputSigningRefusal.TaprootInvalidKey(index)
            else -> return null
        }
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

    /** Whether the 32 bytes of P2TR [script] are an x-only key: with the even prefix, a point on the curve. */
    private fun isTaprootKey(script: ByteVector): Boolean =
        XonlyPublicKey(ByteVector32(script.toByteArray().copyOfRange(2, 34))).publicKey.isValid()

    internal const val OP_RETURN: Byte = 0x6a
}
