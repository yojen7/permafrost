package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.metrovault.domain.service.bitcoin.OutputScripts
import fr.acinq.bitcoin.*
import fr.acinq.bitcoin.psbt.*
import fr.acinq.bitcoin.utils.Either
import java.io.ByteArrayOutputStream

/**
 * Shared utilities and data classes for PSBT operations.
 */
internal object PsbtUtils {

    /**
     * Parses a PSBT from base64, with fallback to strip malformed global xpubs ([readPsbt]).
     *
     * Every PSBT the app reviews and signs reaches here as `ScanPayloadClassifier` hands it on:
     * the scanned bytes, encoded again as canonical base64. So it is decoded strictly, as the
     * classifier decodes what was scanned (`java.util.Base64`'s basic decoder): a character outside
     * the base64 alphabet, whitespace included, makes the text unreadable, where
     * `android.util.Base64` skipped it.
     * @return Parsed Psbt or null if parsing fails
     */
    fun parsePsbt(psbtBase64: String): Psbt? {
        val psbtBytes = try {
            java.util.Base64.getDecoder().decode(psbtBase64)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return readPsbt(psbtBytes)
    }

    /**
     * Reads a PSBT from [psbtBytes], or null when they hold none Permafrost can read: retried with
     * the global xpubs stripped ([stripGlobalXpubs]) when it fails as it is. bitcoin-kmp reads
     * PSBT version 0 only, and can throw on malformed input where it doesn't return a failure, so
     * that is caught here: reading never throws.
     */
    fun readPsbt(psbtBytes: ByteArray): Psbt? {
        read(psbtBytes)?.let { return it }
        val strippedBytes = stripGlobalXpubs(psbtBytes) ?: return null
        return read(strippedBytes)
    }

    private fun read(bytes: ByteArray): Psbt? = runCatching { (Psbt.read(bytes) as? Either.Right)?.value }.getOrNull()

    /**
     * The version [psbtBytes] declare in their global version field (`PSBT_GLOBAL_VERSION`) when
     * that is the reason bitcoin-kmp won't read them: any version but 0, such as the version 2
     * (BIP-370) that Bitcoin Core writes by default. Null when they read, or fail for another
     * reason. Telling the user which version it is changes nothing: such a PSBT is never read,
     * so never signed.
     */
    fun unreadVersion(psbtBytes: ByteArray): Long? = runCatching {
        ((Psbt.read(psbtBytes) as? Either.Left)?.value as? ParseFailure.UnsupportedPsbtVersion)?.version
    }.getOrNull()

    /**
     * Extracts the scriptPubKey from a PSBT input.
     */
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

    /**
     * Extracts the satoshi value from a PSBT input.
     */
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

    /**
     * Extracts an address string from a transaction output; see [describeScript].
     */
    fun extractAddressFromOutput(txOut: TxOut, chainHash: BlockHash): String =
        describeScript(txOut.publicKeyScript, chainHash)

    /**
     * What the review shows for an output [script]: its address when it is one of the five address
     * types and that address pays exactly these bytes ([OutputScripts.addressOf]). A script that
     * would pass for an address but has none ([OutputScripts.isLookalike]) is shown as a
     * non-standard script with its bytes, never as the address it resembles: a witness program
     * that is not P2WPKH, P2WSH or P2TR, such as one of version 1 and 20 bytes (anyone can spend
     * it), whose bech32 encoding would read `bc1p…`, and a template written with a longer push,
     * such as `OP_0 OP_PUSHDATA1 0x14 <20 bytes>`. Any other script is "Unknown". The signing gate
     * refuses a transaction with an output that has no address (`OutputAddressRule`).
     */
    fun describeScript(script: ByteVector, chainHash: BlockHash): String =
        OutputScripts.addressOf(script, chainHash)
            ?: if (OutputScripts.isLookalike(script)) "Non-standard script: ${script.toHex()}" else "Unknown"

    /**
     * Strips global xpub entries (keytype 0x01) from PSBT bytes.
     * This is a workaround for PSBTs with malformed xpub metadata that fail strict validation.
     * The global xpubs are not required for signing - we use derivation paths from inputs instead.
     */
    fun stripGlobalXpubs(psbtBytes: ByteArray): ByteArray? {
        return try {
            // PSBT structure: magic (5) + global section + inputs + outputs
            if (psbtBytes.size < 5) return null

            // Verify magic header: "psbt\xff"
            if (psbtBytes[0] != 0x70.toByte() ||
                psbtBytes[1] != 0x73.toByte() ||
                psbtBytes[2] != 0x62.toByte() ||
                psbtBytes[3] != 0x74.toByte() ||
                psbtBytes[4] != 0xff.toByte()) {
                return null
            }

            val output = ByteArrayOutputStream()
            // Write magic header
            output.write(psbtBytes, 0, 5)

            var pos = 5

            // Parse global section, excluding xpub entries (keytype 0x01)
            while (pos < psbtBytes.size) {
                // Read key length
                val (keyLen, keyLenBytes) = readVarint(psbtBytes, pos)
                if (keyLen == 0L) {
                    // End of global section - write separator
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

                // Read value length
                val (valueLen, valueLenBytes) = readVarint(psbtBytes, pos)
                pos += valueLenBytes
                if (valueLen < 0 || valueLen > psbtBytes.size - pos) return null

                val valueStart = pos
                pos += valueLen.toInt()

                // Skip xpub entries (keytype 0x01), keep everything else
                if (keyFirstByte != 0x01.toByte()) {
                    writeVarint(keyLen, output)
                    output.write(psbtBytes, keyStart, keyLen.toInt())
                    writeVarint(valueLen, output)
                    output.write(psbtBytes, valueStart, valueLen.toInt())
                } else {
                }
            }

            // Copy the rest of the PSBT (inputs and outputs) unchanged
            if (pos < psbtBytes.size) {
                output.write(psbtBytes, pos, psbtBytes.size - pos)
            }

            output.toByteArray()
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Reads a varint from byte array at given position.
     * @return Pair of (value, bytesRead)
     */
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

    /**
     * Writes a varint to output stream.
     */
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
