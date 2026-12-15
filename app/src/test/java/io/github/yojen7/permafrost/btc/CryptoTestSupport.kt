/*
 * Copyright 2020 ACINQ SAS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.ScriptFlags.SCRIPT_VERIFY_DERSIG
import io.github.yojen7.permafrost.btc.ScriptFlags.SCRIPT_VERIFY_LOW_S
import io.github.yojen7.permafrost.btc.ScriptFlags.SCRIPT_VERIFY_STRICTENC
import io.github.yojen7.permafrost.btc.crypto.Digest
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import io.github.yojen7.permafrost.secp256k1.Secp256k1Exception

    /**
     * Computes ecdh using secp256k1's variant: sha256(priv * pub serialized in compressed format)
     *
     * @param priv private value
     * @param pub  public value
     * @return ecdh(priv, pub) as computed by libsecp256k1
     */
    public fun Crypto.ecdh(priv: PrivateKey, pub: PublicKey): ByteArray {
        return Secp256k1.ecdh(priv.value.toByteArray(), pub.value.toByteArray())
    }

    /**
     * Specify how private keys are tweaked when creating Schnorr signatures
     */
    public sealed class TaprootTweak {
        /**
         * private key is tweaked with H_TapTweak(public key) (this is used for key path spending when no scripts are present)
         */
        public data object KeyPathTweak : TaprootTweak()

        /**
         * private key is tweaked with H_TapTweak(public key || merkle_root) (this is used for key path spending, with specific Merkle root of the script tree).
         */
        public data class ScriptPathTweak(val merkleRoot: ByteVector32) : TaprootTweak()
    }

    /**
     * @param data data to sign (32 bytes)
     * @param privateKey private key
     * @param taprootTweak optional tweak to apply to the private key.
     * @param auxrand32 optional auxiliary random data
     * @return the Schnorr signature of data with private key (optionally tweaked with the tapscript merkle root)
     */
    public fun Crypto.signSchnorr(data: ByteVector32, privateKey: PrivateKey, taprootTweak: TaprootTweak?, auxrand32: ByteVector32? = null): ByteVector64 {
        val priv = when (taprootTweak) {
            null -> privateKey
            else -> privateKey.tweak(privateKey.xOnlyPublicKey().tweak(taprootTweak))
        }
        val sig = Secp256k1.signSchnorr(data.toByteArray(), priv.value.toByteArray(), auxrand32?.toByteArray()).byteVector64()
        require(verifySignatureSchnorr(data, sig, priv.xOnlyPublicKey())) { "Cannot create Schnorr signature" }
        return sig
    }

    public fun Crypto.verifySignatureSchnorr(data: ByteVector32, signature: ByteVector, publicKey: XonlyPublicKey): Boolean = try {
        Secp256k1.verifySchnorr(signature.toByteArray(), data.toByteArray(), publicKey.value.toByteArray())
    } catch (_: Throwable) {
        false
    }

    public fun Crypto.isDERSignature(sig: ByteArray): Boolean {
        // Format: 0x30 [total-length] 0x02 [R-length] [R] 0x02 [S-length] [S] [sighash]
        // * total-length: 1-byte length descriptor of everything that follows,
        //   excluding the sighash byte.
        // * R-length: 1-byte length descriptor of the R value that follows.
        // * R: arbitrary-length big-endian encoded R value. It must use the shortest
        //   possible encoding for a positive integers (which means no null bytes at
        //   the start, except a single one when the next byte has its highest bit set).
        // * S-length: 1-byte length descriptor of the S value that follows.
        // * S: arbitrary-length big-endian encoded S value. The same rules apply.
        // * sighash: 1-byte value indicating what data is hashed (not part of the DER
        //   signature)

        // Minimum and maximum size constraints.
        if (sig.size < 9) return false
        if (sig.size > 73) return false

        // A signature is of type 0x30 (compound).
        if (sig[0] != 0x30.toByte()) return false

        // Make sure the length covers the entire signature.
        if (sig[1] != (sig.size - 3).toByte()) return false

        // Extract the length of the R element.
        val lenR = sig[3].toInt() and 0xff

        // Make sure the length of the S element is still inside the signature.
        if (5 + lenR >= sig.size) return false

        // Extract the length of the S element.
        val lenS = sig[5 + lenR].toInt() and 0xff

        // Verify that the length of the signature matches the sum of the length
        // of the elements.
        if (lenR + lenS + 7 != sig.size) return false

        // Check whether the R element is an integer.
        if (sig[2] != 0x02.toByte()) return false

        // Zero-length integers are not allowed for R.
        if (lenR == 0) return false

        // Negative numbers are not allowed for R.
        if ((sig[4].toInt() and 0x80) != 0) return false

        // Null bytes at the start of R are not allowed, unless R would
        // otherwise be interpreted as a negative number.
        if (lenR > 1 && (sig[4] == 0x00.toByte()) && (sig[5].toInt() and 0x80) == 0) return false

        // Check whether the S element is an integer.
        if (sig[lenR + 4] != 0x02.toByte()) return false

        // Zero-length integers are not allowed for S.
        if (lenS == 0) return false

        // Negative numbers are not allowed for S.
        if ((sig[lenR + 6].toInt() and 0x80) != 0) return false

        // Null bytes at the start of S are not allowed, unless S would otherwise be
        // interpreted as a negative number.
        if (lenS > 1 && (sig[lenR + 6] == 0x00.toByte()) && (sig[lenR + 7].toInt() and 0x80) == 0) return false

        return true
    }

    /**
     * @param sig signature (DER encoded, without a trailing sighash byte)
     * @return true if the input is a "low S" signature
     */
    public fun Crypto.isLowDERSignature(sig: ByteArray): Boolean = !Secp256k1.signatureNormalize(Secp256k1.der2compact(sig)).second

    /**
     * @param sig signature (DER encoded + a trailing sighash byte)
     * @return true if the trailing sighash byte is valid
     */
    public fun Crypto.isDefinedHashTypeSignature(sig: ByteArray): Boolean = if (sig.isEmpty()) false else {
        val hashType = (sig.last().toInt() and 0xff) and (SigHash.SIGHASH_ANYONECANPAY.inv())
        !((hashType < SigHash.SIGHASH_ALL || hashType > SigHash.SIGHASH_SINGLE))
    }

    /**
     * @param sig signature in Bitcoin format (DER encoded + 1 trailing sighash byte)
     * @param flags script flags
     * @return true if the signature is properly encoded
     */
    public fun Crypto.checkSignatureEncoding(sig: ByteArray, flags: Int): Boolean {
        // Empty signature. Not strictly DER encoded, but allowed to provide a
        // compact way to provide an invalid signature for use with CHECK(MULTI)SIG
        return when {
            sig.isEmpty() -> true
            (flags and (SCRIPT_VERIFY_DERSIG or SCRIPT_VERIFY_LOW_S or SCRIPT_VERIFY_STRICTENC)) != 0 && !isDERSignature(sig) -> false
            (flags and SCRIPT_VERIFY_LOW_S) != 0 && !isLowDERSignature(sig.dropLast(1).toByteArray()) -> false // drop the sighash byte
            (flags and SCRIPT_VERIFY_STRICTENC) != 0 && !isDefinedHashTypeSignature(sig) -> false
            else -> true
        }
    }

    /**
     * @param key public key
     * @param flags script flags
     * @param sigVersion signature version (legacy or segwit)
     * @return true if the pubkey is properly encoded
     */
    public fun Crypto.checkPubKeyEncoding(key: ByteArray, flags: Int, sigVersion: Int): Boolean {
        if ((flags and SCRIPT_VERIFY_STRICTENC) != 0) {
            require(isPubKeyCompressedOrUncompressed(key)) { "invalid public key" }
        }
        // Only compressed keys are accepted in segwit
        if ((flags and ScriptFlags.SCRIPT_VERIFY_WITNESS_PUBKEYTYPE) != 0 && sigVersion == SigVersion.SIGVERSION_WITNESS_V0) {
            require(isPubKeyCompressed(key)) { "public key must be compressed in segwit" }
        }
        return true
    }

    /**
     * Decode a DER-encoded signature and return a compact signature. Allows for some violations of DER-encoding rules.
     * This is a "port' of Bitcoin Core's ecdsa_signature_parse_der_lax() method at commit d9c7364ac56781a16c7224b2c7a6db9db97f17d8.
     * It is used to verify ECDSA signatures in the context of bitcoin transaction verification.
     * @param derSignature DER-encoded signature
     * @return a compact 64 bytes signature
     */
    public fun Crypto.decodeSignatureLax(derSignature: ByteArray): ByteVector64 = try {
        var pos = 0
        val output = ByteArray(64)

        /* Sequence tag byte */
        require(derSignature[pos++] == 0x30.toByte())

        var lenbyte = derSignature[pos++].toInt() and 0xff
        if (lenbyte and 0x80 != 0) {
            lenbyte -= 0x80
            pos += lenbyte
        }

        require(derSignature[pos++] == 0x02.toByte())

        fun readLength(): Int {
            lenbyte = derSignature[pos++].toInt() and 0xff
            var len = 0
            if (lenbyte and 0x80 != 0) {
                lenbyte -= 0x80
                while (lenbyte > 0 && derSignature[pos] == 0.toByte()) {
                    pos++
                    lenbyte--
                }
                require(lenbyte < 4)
                while (lenbyte > 0) {
                    len = (len shl 8) + (derSignature[pos].toInt() and 0xff)
                    pos++
                    lenbyte--
                }
            } else {
                len = lenbyte
            }
            return len
        }

        /* Integer tag byte for R */
        var rlen = readLength()
        require(rlen <= derSignature.size - pos)
        var rpos = pos
        pos += rlen

        /* Integer tag byte for S */
        require(pos < derSignature.size && derSignature[pos++] == 0x02.toByte())

        /* Integer length for S */
        var slen = readLength()
        require(slen <= derSignature.size - pos)
        var spos = pos

        /* Ignore leading zeroes in R */
        while (rlen > 0 && derSignature[rpos] == 0.toByte()) {
            rlen--
            rpos++
        }
        /* Ignore leading zeroes in S */
        while (slen > 0 && derSignature[spos] == 0.toByte()) {
            slen--
            spos++
        }

        // if r or s are too large, we return an invalid signature
        if (rlen > 32 || slen > 32) return ByteVector64.Zeroes

        /* Copy R value */
        derSignature.copyInto(output, 32 - rlen, rpos, rpos + rlen)

        /* Copy S value */
        derSignature.copyInto(output, 64 - slen, spos, spos + slen)

        // throws if r or s >= n: such signatures are invalid
        Secp256k1.signatureNormalize(output)
        output.byteVector64()
    } catch (_: IllegalArgumentException) {
        ByteVector64.Zeroes
    } catch (_: IndexOutOfBoundsException) {
        ByteVector64.Zeroes
    } catch (_: Secp256k1Exception) {
        ByteVector64.Zeroes
    }

    /**
     * Recover public keys from a signature and the message that was signed. This method will return 2 public keys, and the signature
     * can be verified with both, but only one of them matches that private key that was used to generate the signature.
     * @param sig signature
     * @param message message that was signed
     * @return a (pub1, pub2) tuple where pub1 and pub2 are candidates public keys. If you have the recovery id  then use
     *         pub1 if the recovery id is even and pub2 if it is odd
     */
    public fun Crypto.recoverPublicKey(sig: ByteVector64, message: ByteArray): Pair<PublicKey, PublicKey> {
        val p0 = recoverPublicKey(sig, message, 0)
        val p1 = recoverPublicKey(sig, message, 1)
        return Pair(p0, p1)
    }

    /**
     * Recover public keys from a signature, the message that was signed, and the recovery id (i.e. the sign of
     * the recovered public key)
     * @param sig signature
     * @param message that was signed
     * @recid recovery id
     * @return the recovered public key
     */
    public fun Crypto.recoverPublicKey(sig: ByteVector64, message: ByteArray, recid: Int): PublicKey {
        return PublicKey(PublicKey.compress(Secp256k1.ecdsaRecover(sig.toByteArray(), message, recid)))
    }

    /**
     * @param input data to be hashed
     * @param tag tag name
     * @return the tagged hash of input as defined in BIP340
     */
    public fun Crypto.taggedHash(input: ByteArray, tag: String): ByteVector32 {
        val hashedTag = sha256(tag.encodeToByteArray())
        return sha256(hashedTag + hashedTag + input).byteVector32()
    }
