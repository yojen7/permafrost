package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.internal.OutputScripts
import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.btc.psbt.*
import io.github.yojen7.permafrost.btc.utils.Either
import java.io.ByteArrayOutputStream

internal object PsbtUtils {

    /**
     * As the scan (`ScanPayloadClassifier`), the review and the signer all read the scanned bytes;
     * retried with the global xpubs stripped ([stripGlobalXpubs]). bitcoin-kmp reads PSBT version 0
     * only and turns malformed-input exceptions into a parse failure.
     */
    fun readPsbt(psbtBytes: ByteArray): Psbt? {
        read(psbtBytes)?.let { return it }
        val strippedBytes = stripGlobalXpubs(psbtBytes) ?: return null
        return read(strippedBytes)
    }

    private fun read(bytes: ByteArray): Psbt? = (Psbt.read(bytes) as? Either.Right)?.value

    /**
     * The `PSBT_GLOBAL_VERSION` when it is why bitcoin-kmp won't read [psbtBytes]: any but 0, such as
     * the version 2 (BIP-370) Bitcoin Core writes by default. Such a PSBT is never read, so never signed.
     */
    fun unreadVersion(psbtBytes: ByteArray): Long? =
        ((Psbt.read(psbtBytes) as? Either.Left)?.value as? ParseFailure.UnsupportedPsbtVersion)?.version

    fun getInputScriptPubKey(input: Input): ByteVector? {
        return when (input) {
            is Input.WitnessInput.PartiallySignedWitnessInput -> input.txOut.publicKeyScript
            is Input.WitnessInput.FinalizedWitnessInput -> input.txOut.publicKeyScript
            is Input.NonWitnessInput.PartiallySignedNonWitnessInput -> {
                input.inputTx.txOut.getOrNull(input.outputIndex)?.publicKeyScript
            }
            is Input.NonWitnessInput.FinalizedNonWitnessInput -> {
                input.inputTx.txOut.getOrNull(input.outputIndex)?.publicKeyScript
            }
            is Input.PartiallySignedInputWithoutUtxo -> null
            is Input.FinalizedInputWithoutUtxo -> null
        }
    }

    /** In sats; 0 when the input declares no amount. */
    fun getInputValue(input: Input?): Long {
        return when (input) {
            is Input.WitnessInput.PartiallySignedWitnessInput -> input.amount.toLong()
            is Input.WitnessInput.FinalizedWitnessInput -> input.amount.toLong()
            is Input.NonWitnessInput.PartiallySignedNonWitnessInput -> input.amount.toLong()
            is Input.NonWitnessInput.FinalizedNonWitnessInput -> input.amount.toLong()
            is Input.PartiallySignedInputWithoutUtxo -> 0L
            is Input.FinalizedInputWithoutUtxo -> 0L
            null -> 0L
        }
    }

    fun extractAddressFromOutput(txOut: TxOut, chainHash: BlockHash): String =
        describeScript(txOut.publicKeyScript, chainHash)

    /**
     * A script that would pass for an address but has none ([OutputScripts.isLookalike]) is shown as
     * its bytes, never as the address it resembles. The gate refuses any output with no address.
     */
    fun describeScript(script: ByteVector, chainHash: BlockHash): String =
        OutputScripts.addressOf(script, chainHash)
            ?: if (OutputScripts.isLookalike(script)) "Non-standard script: ${script.toHex()}" else "Unknown"

    /**
     * Drops the global xpub entries (key type 0x01), for PSBTs whose malformed xpub metadata fails
     * strict reading. Signing doesn't need them: it uses the inputs' derivation paths.
     */
    fun stripGlobalXpubs(psbtBytes: ByteArray): ByteArray? {
        return try {
            // PSBT structure: magic (5) + global section + inputs + outputs
            if (psbtBytes.size < 5) return null

            // Magic: "psbt\xff"
            if (psbtBytes[0] != 0x70.toByte() ||
                psbtBytes[1] != 0x73.toByte() ||
                psbtBytes[2] != 0x62.toByte() ||
                psbtBytes[3] != 0x74.toByte() ||
                psbtBytes[4] != 0xff.toByte()) {
                return null
            }

            val output = ByteArrayOutputStream()
            output.write(psbtBytes, 0, 5)

            var pos = 5

            while (pos < psbtBytes.size) {
                val (keyLen, keyLenBytes) = readVarint(psbtBytes, pos)
                if (keyLen == 0L) {
                    // The separator that ends the global map
                    output.write(0x00)
                    pos += keyLenBytes
                    break
                }

                pos += keyLenBytes
                // A 0xFF compact size can read as a negative Long, which would move pos backwards
                // and loop forever. Compare with the bytes left so a huge length cannot overflow.
                if (keyLen < 0 || keyLen > psbtBytes.size - pos) return null

                val keyStart = pos
                val keyFirstByte = psbtBytes[pos]
                pos += keyLen.toInt()

                val (valueLen, valueLenBytes) = readVarint(psbtBytes, pos)
                pos += valueLenBytes
                if (valueLen < 0 || valueLen > psbtBytes.size - pos) return null

                val valueStart = pos
                pos += valueLen.toInt()

                // Key type 0x01 is PSBT_GLOBAL_XPUB
                if (keyFirstByte != 0x01.toByte()) {
                    writeVarint(keyLen, output)
                    output.write(psbtBytes, keyStart, keyLen.toInt())
                    writeVarint(valueLen, output)
                    output.write(psbtBytes, valueStart, valueLen.toInt())
                } else {
                }
            }

            if (pos < psbtBytes.size) {
                output.write(psbtBytes, pos, psbtBytes.size - pos)
            }

            output.toByteArray()
        } catch (e: Exception) {
            null
        }
    }

    /** The compact size at [pos], little-endian, as (value, bytes read); (0, 0) when the bytes run out. */
    fun readVarint(bytes: ByteArray, pos: Int): Pair<Long, Int> {
        if (pos >= bytes.size) return Pair(0, 0)
        val first = bytes[pos].toInt() and 0xFF
        return when {
            first < 0xFD -> Pair(first.toLong(), 1)
            first == 0xFD -> {
                if (pos + 2 >= bytes.size) return Pair(0, 0)
                val v = ((bytes[pos + 1].toInt() and 0xFF) or
                        ((bytes[pos + 2].toInt() and 0xFF) shl 8)).toLong()
                Pair(v, 3)
            }
            first == 0xFE -> {
                if (pos + 4 >= bytes.size) return Pair(0, 0)
                val v = ((bytes[pos + 1].toInt() and 0xFF) or
                        ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                        ((bytes[pos + 3].toInt() and 0xFF) shl 16) or
                        ((bytes[pos + 4].toInt() and 0xFF) shl 24)).toLong() and 0xFFFFFFFFL
                Pair(v, 5)
            }
            else -> {
                if (pos + 8 >= bytes.size) return Pair(0, 0)
                var v = 0L
                for (i in 0..7) {
                    v = v or ((bytes[pos + 1 + i].toLong() and 0xFF) shl (i * 8))
                }
                Pair(v, 9)
            }
        }
    }

    fun writeVarint(value: Long, output: ByteArrayOutputStream) {
        when {
            value < 0xFD -> output.write(value.toInt())
            value <= 0xFFFF -> {
                output.write(0xFD)
                output.write((value and 0xFF).toInt())
                output.write(((value shr 8) and 0xFF).toInt())
            }
            value <= 0xFFFFFFFFL -> {
                output.write(0xFE)
                output.write((value and 0xFF).toInt())
                output.write(((value shr 8) and 0xFF).toInt())
                output.write(((value shr 16) and 0xFF).toInt())
                output.write(((value shr 24) and 0xFF).toInt())
            }
            else -> {
                output.write(0xFF)
                for (i in 0..7) {
                    output.write(((value shr (i * 8)) and 0xFF).toInt())
                }
            }
        }
    }
}
