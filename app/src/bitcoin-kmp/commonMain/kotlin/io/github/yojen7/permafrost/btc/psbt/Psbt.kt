/*
 * Copyright 2021 ACINQ SAS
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

package io.github.yojen7.permafrost.btc.psbt

import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.btc.crypto.Pack
import io.github.yojen7.permafrost.btc.io.ByteArrayInput
import io.github.yojen7.permafrost.btc.io.ByteArrayOutput
import io.github.yojen7.permafrost.btc.io.readNBytes
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.btc.utils.getOrElse
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic

/**
 * A partially signed bitcoin transaction: see https://github.com/bitcoin/bips/blob/master/bip-0174.mediawiki.
 *
 * @param global global psbt data containing the transaction to be signed.
 * @param inputs signing data for each input of the transaction to be signed (order matches the unsigned tx).
 * @param outputs signing data for each output of the transaction to be signed (order matches the unsigned tx).
 */
public data class Psbt(@JvmField val global: Global, @JvmField val inputs: List<Input>, @JvmField val outputs: List<Output>) {

    init {
        require(global.tx.txIn.size == inputs.size) { "there must be one partially signed input per input of the unsigned tx" }
        require(global.tx.txOut.size == outputs.size) { "there must be one partially signed output per output of the unsigned tx" }
    }

    /**
     * Implements the PSBT creator role; initializes a PSBT for the given unsigned transaction.
     *
     * @param tx unsigned transaction skeleton.
     * @return the psbt with empty inputs and outputs.
     */
    public constructor(tx: Transaction) : this(
        Global(Version, tx.copy(txIn = tx.txIn.map { it.copy(signatureScript = ByteVector.empty, witness = ScriptWitness.empty) }), listOf(), listOf()),
        tx.txIn.map { Input.PartiallySignedInputWithoutUtxo(null, mapOf(), setOf(), setOf(), setOf(), setOf(), null, mapOf(), null, listOf()) },
        tx.txOut.map { Output.UnspecifiedOutput(mapOf(), null, mapOf(), listOf()) }
    )

    /**
     * Implements the PSBT signer role: sign a given input.
     * The caller needs to carefully verify that it wants to spend that input, and that the unsigned transaction matches
     * what it expects.
     *
     * @param priv private key used to sign the input.
     * @param outPoint input that should be signed.
     * @return the psbt with a partial signature added (other inputs will not be modified).
     */
    public fun sign(priv: PrivateKey, outPoint: OutPoint): Either<UpdateFailure, SignPsbtResult> {
        val inputIndex = global.tx.txIn.indexOfFirst { it.outPoint == outPoint }
        if (inputIndex < 0) return Either.Left(UpdateFailure.InvalidInput("psbt transaction does not spend the provided outpoint"))
        return sign(priv, inputIndex)
    }

    /**
     * Implements the PSBT signer role: sign a given input.
     * The caller needs to carefully verify that it wants to spend that input, and that the unsigned transaction matches
     * what it expects.
     *
     * @param priv private key used to sign the input.
     * @param inputIndex index of the input that should be signed.
     * @return the psbt with a partial signature added (other inputs will not be modified).
     */
    public fun sign(priv: PrivateKey, inputIndex: Int): Either<UpdateFailure, SignPsbtResult> {
        if (inputIndex >= inputs.size) return Either.Left(UpdateFailure.InvalidInput("input index must exist in the input tx"))
        val input = inputs[inputIndex]
        return sign(priv, inputIndex, input, global).map { SignPsbtResult(this.copy(inputs = inputs.updated(inputIndex, it.first)), it.second) }
    }

    private fun sign(priv: PrivateKey, inputIndex: Int, input: Input, global: Global): Either<UpdateFailure, Pair<Input, ByteVector>> {
        val txIn = global.tx.txIn[inputIndex]
        return when (input) {
            is Input.PartiallySignedInputWithoutUtxo -> Either.Left(UpdateFailure.CannotSignInput(inputIndex, "cannot sign: input hasn't been updated with utxo data"))
            is Input.WitnessInput.PartiallySignedWitnessInput -> {
                if (input.nonWitnessUtxo != null && input.nonWitnessUtxo.txid != txIn.outPoint.txid) {
                    Either.Left(UpdateFailure.InvalidNonWitnessUtxo("non-witness utxo does not match unsigned tx input"))
                } else if (input.nonWitnessUtxo != null && input.nonWitnessUtxo.txOut.size <= txIn.outPoint.index) {
                    Either.Left(UpdateFailure.InvalidNonWitnessUtxo("non-witness utxo index out of bounds"))
                } else if (!Script.isNativeWitnessScript(input.txOut.publicKeyScript) && !Script.isPayToScript(input.txOut.publicKeyScript.toByteArray())) {
                    Either.Left(UpdateFailure.InvalidWitnessUtxo("witness utxo must use native segwit or P2SH embedded segwit"))
                } else {
                    signWitness(priv, inputIndex, input, global)
                }
            }
            is Input.NonWitnessInput.PartiallySignedNonWitnessInput -> Either.Left(UpdateFailure.CannotSignInput(inputIndex, "non-witness signing is not supported"))
            is Input.FinalizedInputWithoutUtxo -> Either.Left(UpdateFailure.CannotSignInput(inputIndex, "cannot sign: input has already been finalized"))
            is Input.WitnessInput.FinalizedWitnessInput -> Either.Left(UpdateFailure.CannotSignInput(inputIndex, "cannot sign: input has already been finalized"))
            is Input.NonWitnessInput.FinalizedNonWitnessInput -> Either.Left(UpdateFailure.CannotSignInput(inputIndex, "cannot sign: input has already been finalized"))

        }
    }

    private fun signWitness(priv: PrivateKey, inputIndex: Int, input: Input.WitnessInput.PartiallySignedWitnessInput, global: Global): Either<UpdateFailure, Pair<Input.WitnessInput.PartiallySignedWitnessInput, ByteVector>> {
        val pubkeyScript = runCatching {
            Script.parse(input.txOut.publicKeyScript)
        }.getOrElse {
            return Either.Left(UpdateFailure.InvalidWitnessUtxo("failed to parse pubkeyScript"))
        }
        if (!Script.isPay2wpkh(pubkeyScript)) {
            return Either.Left(UpdateFailure.InvalidWitnessUtxo("only P2WPKH inputs are supported"))
        }
        val pubkeyHash = (pubkeyScript[1] as OP_PUSHDATA).data.toByteArray()
        val signingScript = Script.pay2pkh(pubkeyHash)
        val sig = ByteVector(global.tx.signInput(inputIndex, signingScript, input.sighashType ?: SigHash.SIGHASH_ALL, input.amount, SigVersion.SIGVERSION_WITNESS_V0, priv))
        return Either.Right(Pair(input.copy(partialSigs = input.partialSigs + (priv.publicKey() to sig)), sig))
    }

    public companion object {

        /** Only version 0 is supported for now. */
        public const val Version: Long = 0

        @JvmStatic
        public fun write(psbt: Psbt): ByteVector {
            val output = ByteArrayOutput()
            write(psbt, output)
            return ByteVector(output.toByteArray())
        }

        @JvmStatic
        public fun write(psbt: Psbt, out: io.github.yojen7.permafrost.btc.io.Output) {
            /********** Magic header **********/
            out.write(0x70)
            out.write(0x73)
            out.write(0x62)
            out.write(0x74)
            out.write(0xff)

            /********** Global types **********/
            writeDataEntry(DataEntry(ByteVector("00"), ByteVector(Transaction.write(psbt.global.tx, Protocol.PROTOCOL_VERSION or Transaction.SERIALIZE_TRANSACTION_NO_WITNESS))), out)
            psbt.global.extendedPublicKeys.forEach { xpub ->
                val key = ByteArrayOutput()
                key.write(0x01) // <keytype>
                Pack.writeInt32BE(xpub.prefix.toInt(), key)
                xpub.extendedPublicKey.write(key)
                val value = ByteArrayOutput()
                Pack.writeInt32BE(xpub.masterKeyFingerprint.toInt(), value)
                xpub.extendedPublicKey.path.path.forEach { child -> Pack.writeInt32LE(child.toInt(), value) }
                writeDataEntry(DataEntry(ByteVector(key.toByteArray()), ByteVector(value.toByteArray())), out)
            }
            if (psbt.global.version > 0) {
                writeDataEntry(DataEntry(ByteVector("fb"), ByteVector(Pack.writeInt32LE(psbt.global.version.toInt()))), out)
            }
            psbt.global.unknown.forEach { writeDataEntry(it, out) }
            out.write(0x00) // separator

            /********** Inputs **********/
            psbt.inputs.forEach { input ->
                input.nonWitnessUtxo?.let { writeDataEntry(DataEntry(ByteVector("00"), ByteVector(Transaction.write(it))), out) }
                input.witnessUtxo?.let { writeDataEntry(DataEntry(ByteVector("01"), ByteVector(TxOut.write(it))), out) }
                sortPublicKeys(input.partialSigs).forEach { (publicKey, signature) -> writeDataEntry(DataEntry(ByteVector("02") + publicKey.value, signature), out) }
                input.sighashType?.let { writeDataEntry(DataEntry(ByteVector("03"), ByteVector(Pack.writeInt32LE(it))), out) }
                input.redeemScript?.let { writeDataEntry(DataEntry(ByteVector("04"), ByteVector(Script.write(it))), out) }
                input.witnessScript?.let { writeDataEntry(DataEntry(ByteVector("05"), ByteVector(Script.write(it))), out) }
                sortPublicKeys(input.derivationPaths).forEach { (publicKey, path) ->
                    val key = ByteVector("06") + publicKey.value
                    val value = ByteVector(Pack.writeInt32BE(path.masterKeyFingerprint.toInt())).concat(path.keyPath.path.map { ByteVector(Pack.writeInt32LE(it.toInt())) })
                    writeDataEntry(DataEntry(key, value), out)
                }
                input.scriptSig?.let { writeDataEntry(DataEntry(ByteVector("07"), ByteVector(Script.write(it))), out) }
                input.scriptWitness?.let { writeDataEntry(DataEntry(ByteVector("08"), ByteVector(ScriptWitness.write(it))), out) }
                input.ripemd160.forEach { writeDataEntry(DataEntry(ByteVector("0a") + Crypto.ripemd160(it), it), out) }
                input.sha256.forEach { writeDataEntry(DataEntry(ByteVector("0b") + Crypto.sha256(it), it), out) }
                input.hash160.forEach { writeDataEntry(DataEntry(ByteVector("0c") + Crypto.hash160(it), it), out) }
                input.hash256.forEach { writeDataEntry(DataEntry(ByteVector("0d") + Crypto.hash256(it), it), out) }
                input.taprootKeySignature?.let { writeDataEntry(DataEntry(ByteVector("13"), it), out) }
                sortXonlyPublicKeys(input.taprootDerivationPaths).forEach { (publicKey, path) ->
                    val key = ByteVector("16") + publicKey.value
                    val value = path.write().byteVector()
                    writeDataEntry(DataEntry(key, value), out)
                }
                input.taprootInternalKey?.let { writeDataEntry(DataEntry(ByteVector("17"), it.value), out) }
                input.unknown.forEach { writeDataEntry(it, out) }
                out.write(0x00) // separator
            }

            /********** Outputs **********/
            psbt.outputs.forEach { output ->
                output.redeemScript?.let { writeDataEntry(DataEntry(ByteVector("00"), ByteVector(Script.write(it))), out) }
                output.witnessScript?.let { writeDataEntry(DataEntry(ByteVector("01"), ByteVector(Script.write(it))), out) }
                sortPublicKeys(output.derivationPaths).forEach { (publicKey, path) ->
                    val key = ByteVector("02") + publicKey.value
                    val value = ByteVector(Pack.writeInt32BE(path.masterKeyFingerprint.toInt())).concat(path.keyPath.path.map { ByteVector(Pack.writeInt32LE(it.toInt())) })
                    writeDataEntry(DataEntry(key, value), out)
                }
                output.taprootInternalKey?.let { writeDataEntry(DataEntry(ByteVector("05"), it.value), out) }
                sortXonlyPublicKeys(output.taprootDerivationPaths).forEach { (publicKey, path) ->
                    val key = ByteVector("07") + publicKey.value
                    val value = path.write().byteVector()
                    writeDataEntry(DataEntry(key, value), out)
                }
                output.unknown.forEach { writeDataEntry(it, out) }
                out.write(0x00) // separator
            }
        }

        /** We use lexicographic ordering on the public keys. */
        private fun <T> sortPublicKeys(publicKeys: Map<PublicKey, T>): List<Pair<PublicKey, T>> {
            return publicKeys.toList().sortedWith { a, b -> LexicographicalOrdering.compare(a.first, b.first) }
        }

        /** We use lexicographic ordering on the public keys. */
        private fun <T> sortXonlyPublicKeys(publicKeys: Map<XonlyPublicKey, T>): List<Pair<XonlyPublicKey, T>> {
            return publicKeys.toList().sortedWith { a, b -> LexicographicalOrdering.compare(a.first, b.first) }
        }

        private fun writeDataEntry(entry: DataEntry, output: io.github.yojen7.permafrost.btc.io.Output) {
            BtcSerializer.writeVarint(entry.key.size(), output)
            output.write(entry.key.bytes)
            BtcSerializer.writeVarint(entry.value.size(), output)
            output.write(entry.value.bytes)
        }

        @JvmStatic
        public fun read(input: ByteVector): Either<ParseFailure, Psbt> = read(ByteArrayInput(input.toByteArray()))

        @JvmStatic
        public fun read(input: ByteArray): Either<ParseFailure, Psbt> = read(ByteArrayInput(input))

        @JvmStatic
        public fun read(input: io.github.yojen7.permafrost.btc.io.Input): Either<ParseFailure, Psbt> = try {
            readOrThrow(input)
        } catch (_: Exception) {
            Either.Left(ParseFailure.InvalidContent)
        }

        private fun readOrThrow(input: io.github.yojen7.permafrost.btc.io.Input): Either<ParseFailure, Psbt> {
            /********** Magic header **********/
            if (input.read() != 0x70 || input.read() != 0x73 || input.read() != 0x62 || input.read() != 0x74) {
                return Either.Left(ParseFailure.InvalidMagicBytes)
            }
            if (input.read() != 0xff) {
                return Either.Left(ParseFailure.InvalidSeparator)
            }

            /********** Global types **********/
            val global = run {
                val globalMap = readDataMap(input).getOrElse {
                    return when (it) {
                        is ReadEntryFailure.DuplicateKeys -> Either.Left(ParseFailure.DuplicateKeys)
                        else -> Either.Left(ParseFailure.InvalidContent)
                    }
                }
                val keyTypes = setOf(0x00.toByte(), 0x01.toByte(), 0xfb.toByte())
                val (known, unknown) = globalMap.partition { keyTypes.contains(it.key[0]) }
                val version = known.find { it.key[0] == 0xfb.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidPsbtVersion("version key must contain exactly 1 byte"))
                        it.value.size() != 4 -> return Either.Left(ParseFailure.InvalidPsbtVersion("version must contain exactly 4 bytes"))
                        else -> {
                            val v = Pack.int32LE(it.value.bytes).toUInt().toLong()
                            when {
                                v > Version -> return Either.Left(ParseFailure.UnsupportedPsbtVersion(v))
                                else -> v
                            }
                        }
                    }
                } ?: 0L
                val tx = known.find { it.key[0] == 0x00.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidGlobalTx("global tx key must contain exactly 1 byte"))
                        else -> {
                            val tx = try {
                                readValue(it.value) { input -> Transaction.read(input, Protocol.PROTOCOL_VERSION or Transaction.SERIALIZE_TRANSACTION_NO_WITNESS) }
                            } catch (e: Exception) {
                                return Either.Left(ParseFailure.InvalidGlobalTx(e.message ?: "failed to parse transaction"))
                            }
                            when {
                                tx.txIn.any { input -> input.hasWitness || !input.signatureScript.isEmpty() } -> return Either.Left(ParseFailure.InvalidGlobalTx("global tx inputs must have empty scriptSigs and witness"))
                                else -> tx
                            }
                        }
                    }
                } ?: return Either.Left(ParseFailure.GlobalTxMissing)
                val xpubs = known.filter { it.key[0] == 0x01.toByte() }.map {
                    when {
                        it.key.size() != 79 -> return Either.Left(ParseFailure.InvalidExtendedPublicKey("<xpub> must contain 78 bytes"))
                        else -> {
                            val xpub = ByteArrayInput(it.key.drop(1).toByteArray())
                            val prefix = Pack.int32BE(xpub).toUInt().toLong()
                            val depth = xpub.read()
                            val parent = Pack.int32BE(xpub).toUInt().toLong()
                            val childNumber = Pack.int32BE(xpub).toUInt().toLong()
                            val chainCode = ByteVector32(xpub.readNBytes(32)!!)
                            val publicKey = ByteVector(xpub.readNBytes(33)!!)
                            when {
                                it.value.size() != 4 * (depth + 1) -> return Either.Left(ParseFailure.InvalidExtendedPublicKey("<xpub> must contain the master key fingerprint and derivation path"))
                                else -> {
                                    val masterKeyFingerprint = Pack.int32BE(it.value.take(4).toByteArray()).toUInt().toLong()
                                    val derivationPath = KeyPath((0 until depth).map { i -> Pack.int32LE(it.value.slice(4 * (i + 1), 4 * (i + 2)).toByteArray()).toUInt().toLong() })
                                    when {
                                        derivationPath.lastChildNumber != childNumber -> return Either.Left(ParseFailure.InvalidExtendedPublicKey("<xpub> last child number mismatch"))
                                        else -> try {
                                            ExtendedPublicKeyWithMaster(prefix, masterKeyFingerprint, DeterministicWallet.ExtendedPublicKey(publicKey, chainCode, depth, derivationPath, parent))
                                        } catch (e: Exception) {
                                            return Either.Left(ParseFailure.InvalidExtendedPublicKey(e.message ?: "invalid extended public key"))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Global(version, tx, xpubs, unknown)
            }

            /********** Inputs **********/
            val inputs = global.tx.txIn.map { txIn ->
                val keyTypes = setOf<Byte>(0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x13, 0x16, 0x17, 0x0a, 0x0b, 0x0c, 0x0d)
                val entries = readDataMap(input).getOrElse {
                    return when (it) {
                        is ReadEntryFailure.DuplicateKeys -> Either.Left(ParseFailure.DuplicateKeys)
                        else -> Either.Left(ParseFailure.InvalidContent)
                    }
                }
                val (known, unknown) = entries.partition { keyTypes.contains(it.key[0]) }
                val nonWitnessUtxo = known.find { it.key[0] == 0x00.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxInput("non-witness utxo key must contain exactly 1 byte"))
                        else -> {
                            val inputTx = try {
                                readValue(it.value) { input -> Transaction.read(input) }
                            } catch (e: Exception) {
                                return Either.Left(ParseFailure.InvalidTxInput(e.message ?: "failed to parse transaction"))
                            }
                            when {
                                inputTx.txid != txIn.outPoint.txid || txIn.outPoint.index >= inputTx.txOut.size -> return Either.Left(ParseFailure.InvalidTxInput("non-witness utxo does not match psbt outpoint"))
                                else -> inputTx
                            }
                        }
                    }
                }
                val witnessUtxo = known.find { it.key[0] == 0x01.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxInput("witness utxo key must contain exactly 1 byte"))
                        else -> {
                            val txOut = try {
                                readValue(it.value) { input -> TxOut.read(input) }
                            } catch (e: Exception) {
                                return Either.Left(ParseFailure.InvalidTxInput(e.message ?: "failed to parse transaction output"))
                            }
                            nonWitnessUtxo?.let { tx -> if (tx.txOut[txIn.outPoint.index.toInt()] != txOut) return Either.Left(ParseFailure.InvalidTxInput("witness utxo does not match non-witness utxo output")) }
                            txOut
                        }
                    }
                }
                val partialSigs = known.filter { it.key[0] == 0x02.toByte() }.map {
                    when {
                        it.key.size() != 34 -> return Either.Left(ParseFailure.InvalidTxInput("public key must contain exactly 33 bytes"))
                        else -> PublicKey(it.key.drop(1)) to it.value
                    }
                }.toMap()
                val sighashType = known.find { it.key[0] == 0x03.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxInput("sighash type key must contain exactly 1 byte"))
                        it.value.size() != 4 -> return Either.Left(ParseFailure.InvalidTxInput("sighash type must contain exactly 4 bytes"))
                        else -> Pack.int32LE(it.value.bytes)
                    }
                }
                val redeemScript = known.find { it.key[0] == 0x04.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxInput("redeem script key must contain exactly 1 byte"))
                        else -> runCatching { Script.parse(it.value) }.getOrElse { return Either.Left(ParseFailure.InvalidTxInput("failed to parse redeem script")) }
                    }
                }
                val witnessScript = known.find { it.key[0] == 0x05.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxInput("witness script key must contain exactly 1 byte"))
                        else -> runCatching { Script.parse(it.value) }.getOrElse { return Either.Left(ParseFailure.InvalidTxInput("failed to parse witness script")) }
                    }
                }
                val derivationPaths = known.filter { it.key[0] == 0x06.toByte() }.map {
                    when {
                        it.key.size() != 34 -> return Either.Left(ParseFailure.InvalidTxInput("bip32 derivation public key must contain exactly 33 bytes"))
                        it.value.size() < 4 || it.value.size() % 4 != 0 -> return Either.Left(ParseFailure.InvalidTxInput("bip32 derivation must contain master key fingerprint and child indexes"))
                        else -> {
                            val publicKey = PublicKey(it.key.drop(1))
                            val masterKeyFingerprint = Pack.int32BE(it.value.take(4).toByteArray()).toUInt().toLong()
                            val childCount = (it.value.size() / 4) - 1
                            val derivationPath = KeyPath((0 until childCount).map { i -> Pack.int32LE(it.value.slice(4 * (i + 1), 4 * (i + 2)).toByteArray()).toUInt().toLong() })
                            publicKey to KeyPathWithMaster(masterKeyFingerprint, derivationPath)
                        }
                    }
                }.toMap()
                val scriptSig = known.find { it.key[0] == 0x07.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxInput("script sig key must contain exactly 1 byte"))
                        else -> runCatching { Script.parse(it.value) }.getOrElse { return Either.Left(ParseFailure.InvalidTxInput("failed to parse script sig")) }
                    }
                }
                val scriptWitness = known.find { it.key[0] == 0x08.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxInput("script witness key must contain exactly 1 byte"))
                        else -> try {
                            readValue(it.value) { input -> ScriptWitness.read(input) }
                        } catch (e: Exception) {
                            return Either.Left(ParseFailure.InvalidTxInput(e.message ?: "failed to parse script witness"))
                        }
                    }
                }
                val taprootKeySignature = known.find { it.key[0] == 0x13.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxInput("taproot keypath signature key must contain exactly 1 byte"))
                        it.value.size() != 64 && it.value.size() != 65 -> return Either.Left(ParseFailure.InvalidTxInput("taproot keypath signature must contain 64 or 65 bytes"))
                        else -> it.value
                    }
                }
                val taprootDerivationPaths = known.filter { it.key[0] == 0x16.toByte() }.map {
                    when {
                        it.key.size() != 33 -> return Either.Left(ParseFailure.InvalidTxInput("taproot derivation path key must contain exactly 32 bytes"))
                        else -> runCatching {
                            val xonlyPublicKey = XonlyPublicKey(it.key.drop(1).toByteArray().byteVector32())
                            val path = TaprootBip32DerivationPath.read(it.value.toByteArray())
                            xonlyPublicKey to path
                        }.getOrElse { return Either.Left(ParseFailure.InvalidTxInput("invalid taproot derivation path")) }
                    }
                }.toMap()
                val taprootInternalKey = known.find { it.key[0] == 0x17.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxInput("taproot internal key entry must have an empty key"))
                        it.value.size() != 32 -> return Either.Left(ParseFailure.InvalidTxInput("taproot internal key entry must have a 32 bytes value"))
                        else -> XonlyPublicKey(it.value.toByteArray().byteVector32())
                    }
                }
                val ripemd160Preimages = known.filter { it.key[0] == 0x0a.toByte() }.map {
                    when {
                        it.key.size() != 21 -> return Either.Left(ParseFailure.InvalidTxInput("ripemd160 hash must contain exactly 20 bytes"))
                        !it.key.drop(1).contentEquals(Crypto.ripemd160(it.value)) -> return Either.Left(ParseFailure.InvalidTxInput("invalid ripemd160 preimage"))
                        else -> it.value
                    }
                }.toSet()
                val sha256Preimages = known.filter { it.key[0] == 0x0b.toByte() }.map {
                    when {
                        it.key.size() != 33 -> return Either.Left(ParseFailure.InvalidTxInput("sha256 hash must contain exactly 32 bytes"))
                        !it.key.drop(1).contentEquals(Crypto.sha256(it.value)) -> return Either.Left(ParseFailure.InvalidTxInput("invalid sha256 preimage"))
                        else -> it.value
                    }
                }.toSet()
                val hash160Preimages = known.filter { it.key[0] == 0x0c.toByte() }.map {
                    when {
                        it.key.size() != 21 -> return Either.Left(ParseFailure.InvalidTxInput("hash160 hash must contain exactly 20 bytes"))
                        !it.key.drop(1).contentEquals(Crypto.hash160(it.value)) -> return Either.Left(ParseFailure.InvalidTxInput("invalid hash160 preimage"))
                        else -> it.value
                    }
                }.toSet()
                val hash256Preimages = known.filter { it.key[0] == 0x0d.toByte() }.map {
                    when {
                        it.key.size() != 33 -> return Either.Left(ParseFailure.InvalidTxInput("hash256 hash must contain exactly 32 bytes"))
                        !it.key.drop(1).contentEquals(Crypto.hash256(it.value)) -> return Either.Left(ParseFailure.InvalidTxInput("invalid hash256 preimage"))
                        else -> it.value
                    }
                }.toSet()
                createInput(
                    txIn,
                    nonWitnessUtxo,
                    witnessUtxo,
                    sighashType,
                    partialSigs,
                    derivationPaths,
                    redeemScript,
                    witnessScript,
                    scriptSig,
                    scriptWitness,
                    ripemd160Preimages,
                    sha256Preimages,
                    hash160Preimages,
                    hash256Preimages,
                    taprootKeySignature,
                    taprootDerivationPaths,
                    taprootInternalKey,
                    unknown
                )
            }

            /********** Outputs **********/
            val outputs = global.tx.txOut.map {
                val keyTypes = setOf<Byte>(0x00, 0x01, 0x02, 0x05, 0x07)
                val entries = readDataMap(input).getOrElse {
                    return when (it) {
                        is ReadEntryFailure.DuplicateKeys -> Either.Left(ParseFailure.DuplicateKeys)
                        else -> Either.Left(ParseFailure.InvalidContent)
                    }
                }
                val (known, unknown) = entries.partition { keyTypes.contains(it.key[0]) }
                val redeemScript = known.find { it.key[0] == 0x00.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxOutput("redeem script key must contain exactly 1 byte"))
                        else -> runCatching { Script.parse(it.value) }.getOrElse { return Either.Left(ParseFailure.InvalidTxOutput("failed to parse redeem script")) }
                    }
                }
                val witnessScript = known.find { it.key[0] == 0x01.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxOutput("witness script key must contain exactly 1 byte"))
                        else -> runCatching { Script.parse(it.value) }.getOrElse { return Either.Left(ParseFailure.InvalidTxOutput("failed to parse witness script")) }
                    }
                }
                val derivationPaths = known.filter { it.key[0] == 0x02.toByte() }.map {
                    when {
                        it.key.size() != 34 -> return Either.Left(ParseFailure.InvalidTxOutput("bip32 derivation public key must contain exactly 33 bytes"))
                        it.value.size() < 4 || it.value.size() % 4 != 0 -> return Either.Left(ParseFailure.InvalidTxOutput("bip32 derivation must contain master key fingerprint and child indexes"))
                        else -> {
                            val publicKey = PublicKey(it.key.drop(1))
                            val masterKeyFingerprint = Pack.int32BE(it.value.take(4).toByteArray()).toUInt().toLong()
                            val childCount = (it.value.size() / 4) - 1
                            val derivationPath = KeyPath((0 until childCount).map { i -> Pack.int32LE(it.value.slice(4 * (i + 1), 4 * (i + 2)).toByteArray()).toUInt().toLong() })
                            publicKey to KeyPathWithMaster(masterKeyFingerprint, derivationPath)
                        }
                    }
                }.toMap()
                val taprootInternalKey = known.find { it.key[0] == 0x05.toByte() }?.let {
                    when {
                        it.key.size() != 1 -> return Either.Left(ParseFailure.InvalidTxOutput("taproot internal key entry must have an empty key"))
                        it.value.size() != 32 -> return Either.Left(ParseFailure.InvalidTxOutput("taproot internal key entry must have a 32 bytes value"))
                        else -> XonlyPublicKey(it.value.toByteArray().byteVector32())
                    }
                }
                val taprootDerivationPaths = known.filter { it.key[0] == 0x07.toByte() }.map {
                    when {
                        it.key.size() != 33 -> return Either.Left(ParseFailure.InvalidTxOutput("taproot derivation path key must contain exactly 32 bytes"))
                        else -> runCatching {
                            val xonlyPublicKey = XonlyPublicKey(it.key.drop(1).toByteArray().byteVector32())
                            val path = TaprootBip32DerivationPath.read(it.value.toByteArray())
                            xonlyPublicKey to path
                        }.getOrElse { return Either.Left(ParseFailure.InvalidTxOutput("invalid taproot derivation path")) }
                    }
                }.toMap()
                createOutput(redeemScript, witnessScript, derivationPaths, taprootInternalKey, taprootDerivationPaths, unknown)
            }

            return if (input.availableBytes != 0) {
                Either.Left(ParseFailure.InvalidContent)
            } else {
                Either.Right(Psbt(global, inputs, outputs))
            }
        }

        private fun <T> readValue(value: ByteVector, parse: (io.github.yojen7.permafrost.btc.io.Input) -> T): T {
            val input = ByteArrayInput(value.toByteArray())
            val parsed = parse(input)
            require(input.availableBytes == 0) { "value contains trailing bytes" }
            return parsed
        }

        private fun createInput(
            txIn: TxIn,
            nonWitnessUtxo: Transaction?,
            witnessUtxo: TxOut?,
            sighashType: Int?,
            partialSigs: Map<PublicKey, ByteVector>,
            derivationPaths: Map<PublicKey, KeyPathWithMaster>,
            redeemScript: List<ScriptElt>?,
            witnessScript: List<ScriptElt>?,
            scriptSig: List<ScriptElt>?,
            scriptWitness: ScriptWitness?,
            ripemd160: Set<ByteVector>,
            sha256: Set<ByteVector>,
            hash160: Set<ByteVector>,
            hash256: Set<ByteVector>,
            taprootKeySignature: ByteVector?,
            taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath>,
            taprootInternalKey: XonlyPublicKey?,
            unknown: List<DataEntry>
        ): Input {
            val outputIndex = txIn.outPoint.index.toInt()
            val emptied = redeemScript == null && witnessScript == null && partialSigs.isEmpty() && derivationPaths.isEmpty() && sighashType == null
            return when {
                // @formatter:off
                // If the input is P2A, it doesn't need any signature to be finalized, anyone can spend it.
                witnessUtxo != null && witnessUtxo.publicKeyScript == Script.write(Script.pay2anchor).byteVector() -> Input.WitnessInput.FinalizedWitnessInput(witnessUtxo, nonWitnessUtxo, Script.witnessPay2anchor, scriptSig, ripemd160, sha256, hash160, hash256, unknown)
                nonWitnessUtxo != null && nonWitnessUtxo.txOut[outputIndex].publicKeyScript == Script.write(Script.pay2anchor).byteVector() -> Input.WitnessInput.FinalizedWitnessInput(nonWitnessUtxo.txOut[outputIndex], nonWitnessUtxo, Script.witnessPay2anchor, scriptSig, ripemd160, sha256, hash160, hash256, unknown)
                // If the input is finalized, it must have been emptied otherwise it's invalid.
                witnessUtxo != null && scriptWitness != null && emptied -> Input.WitnessInput.FinalizedWitnessInput(witnessUtxo, nonWitnessUtxo, scriptWitness, scriptSig, ripemd160, sha256, hash160, hash256, unknown)
                nonWitnessUtxo != null && scriptSig != null && emptied -> Input.NonWitnessInput.FinalizedNonWitnessInput(nonWitnessUtxo, txIn.outPoint.index.toInt(), scriptSig, ripemd160, sha256, hash160, hash256, unknown)
                (scriptSig != null || scriptWitness != null) && emptied -> Input.FinalizedInputWithoutUtxo(scriptWitness, scriptSig, ripemd160, sha256, hash160, hash256, unknown)
                witnessUtxo != null -> Input.WitnessInput.PartiallySignedWitnessInput(witnessUtxo, nonWitnessUtxo, sighashType, partialSigs, derivationPaths, redeemScript, witnessScript, ripemd160, sha256, hash160, hash256, taprootKeySignature, taprootDerivationPaths, taprootInternalKey, unknown)
                nonWitnessUtxo != null -> Input.NonWitnessInput.PartiallySignedNonWitnessInput(nonWitnessUtxo, txIn.outPoint.index.toInt(), sighashType, partialSigs, derivationPaths, redeemScript, ripemd160, sha256, hash160, hash256, unknown)
                else -> Input.PartiallySignedInputWithoutUtxo(sighashType, derivationPaths, ripemd160, sha256, hash160, hash256, taprootKeySignature, taprootDerivationPaths, taprootInternalKey, unknown)
                // @formatter:on
            }
        }

        private fun createOutput(
            redeemScript: List<ScriptElt>?,
            witnessScript: List<ScriptElt>?,
            derivationPaths: Map<PublicKey, KeyPathWithMaster>,
            taprootInternalKey: XonlyPublicKey?,
            taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath>,
            unknown: List<DataEntry>
        ): Output = when {
            witnessScript != null -> Output.WitnessOutput(witnessScript, redeemScript, derivationPaths, taprootInternalKey, taprootDerivationPaths, unknown)
            redeemScript != null -> Output.NonWitnessOutput(redeemScript, derivationPaths, unknown)
            else -> Output.UnspecifiedOutput(derivationPaths, taprootInternalKey, taprootDerivationPaths, unknown)
        }

        private sealed class ReadEntryFailure {
            object DuplicateKeys : ReadEntryFailure()
            object InvalidData : ReadEntryFailure()
            object EndOfDataMap : ReadEntryFailure()
        }

        private fun readDataMap(input: io.github.yojen7.permafrost.btc.io.Input): Either<ReadEntryFailure, List<DataEntry>> {
            // NB: entries are accumulated in a mutable list, copying an immutable list for each entry makes parsing quadratic in the number of entries.
            val entries = ArrayList<DataEntry>()
            while (true) {
                when (val result = readDataEntry(input)) {
                    is Either.Right -> entries.add(result.value)
                    is Either.Left -> return when (result.value) {
                        is ReadEntryFailure.EndOfDataMap -> {
                            if (entries.map { it.key }.toSet().size != entries.size) {
                                Either.Left(ReadEntryFailure.DuplicateKeys)
                            } else {
                                Either.Right(entries)
                            }
                        }

                        is ReadEntryFailure.InvalidData -> Either.Left(ReadEntryFailure.InvalidData)
                        else -> Either.Left(result.value)
                    }
                }
            }
        }

        private fun readDataEntry(input: io.github.yojen7.permafrost.btc.io.Input): Either<ReadEntryFailure, DataEntry> {
            if (input.availableBytes == 0) return Either.Left(ReadEntryFailure.InvalidData)
            val keyLength = BtcSerializer.varint(input).toInt()
            if (keyLength == 0) return Either.Left(ReadEntryFailure.EndOfDataMap)
            val key = input.readNBytes(keyLength) ?: return Either.Left(ReadEntryFailure.InvalidData)

            if (input.availableBytes == 0) return Either.Left(ReadEntryFailure.InvalidData)
            val valueLength = BtcSerializer.varint(input).toInt()
            val value = input.readNBytes(valueLength) ?: return Either.Left(ReadEntryFailure.InvalidData)

            return Either.Right(DataEntry(ByteVector(key), ByteVector(value)))
        }
    }

}

/**
 * @param prefix extended public key version bytes.
 * @param masterKeyFingerprint fingerprint of the master key.
 * @param extendedPublicKey BIP32 extended public key.
 */
public data class ExtendedPublicKeyWithMaster(@JvmField val prefix: Long, @JvmField val masterKeyFingerprint: Long, @JvmField val extendedPublicKey: DeterministicWallet.ExtendedPublicKey)

/**
 * @param masterKeyFingerprint fingerprint of the master key.
 * @param keyPath bip 32 derivation path.
 */
public data class KeyPathWithMaster(@JvmField val masterKeyFingerprint: Long, @JvmField val keyPath: KeyPath)

/**
 * @param masterKeyFingerprint fingerprint of the master key.
 * @param keyPath bip 32 derivation path.
 */
public data class TaprootBip32DerivationPath(@JvmField val leaves: List<ByteVector32>, @JvmField val masterKeyFingerprint: Long, @JvmField val keyPath: KeyPath) {
    public fun write(): ByteArray {
        val out = ByteArrayOutput()
        BtcSerializer.writeVarint(leaves.size, out)
        leaves.forEach { BtcSerializer.writeBytes(it, out) }
        BtcSerializer.writeBytes(ByteVector(Pack.writeInt32BE(masterKeyFingerprint.toInt())).concat(keyPath.path.map { ByteVector(Pack.writeInt32LE(it.toInt())) }), out)
        return out.toByteArray()
    }

    public companion object {
        public fun read(bin: ByteArray): TaprootBip32DerivationPath {
            val input = ByteArrayInput(bin)
            val numLeaves = BtcSerializer.varint(input).toInt()
            val leaves = (0 until numLeaves).map { BtcSerializer.bytes(input, 32).byteVector32() }
            // The fingerprint is an unsigned 32-bit value: convert through UInt so that fingerprints whose high bit is
            // set do not sign-extend into a negative Long. This matches how PSBT_IN_BIP32_DERIVATION and
            // PSBT_GLOBAL_XPUB fingerprints are parsed elsewhere in this file.
            val masterKeyFingerprint = Pack.int32BE(input).toUInt().toLong()
            require(input.availableBytes % 4 == 0) { "taproot derivation path must contain whole child indexes" }
            val childCount = (input.availableBytes / 4)
            val keyPath = KeyPath((0 until childCount).map { _ -> Pack.int32LE(input).toUInt().toLong() })
            require(input.availableBytes == 0) { "taproot derivation path contains trailing bytes" }
            return TaprootBip32DerivationPath(leaves, masterKeyFingerprint, keyPath)
        }
    }
}

public data class DataEntry(@JvmField val key: ByteVector, @JvmField val value: ByteVector)

/**
 * Global data for the PSBT.
 *
 * @param version psbt version.
 * @param tx partially signed transaction. NB: the transaction must be serialized with the "old" format (without witnesses).
 * @param extendedPublicKeys (optional) extended public keys used when signing inputs and producing outputs.
 * @param unknown (optional) unknown global entries.
 */
public data class Global(
    @JvmField val version: Long,
    @JvmField val tx: Transaction,
    @JvmField val extendedPublicKeys: List<ExtendedPublicKeyWithMaster>,
    @JvmField val unknown: List<DataEntry>
)

/** A PSBT input. A valid PSBT must contain one such input per input of the [[Global.tx]]. */
public sealed class Input {
    // @formatter:off
    /** Non-witness utxo, used when spending non-segwit outputs (may also be included when spending segwit outputs). */
    public abstract val nonWitnessUtxo: Transaction?
    /** Witness utxo, used when spending segwit outputs. */
    public abstract val witnessUtxo: TxOut?
    /** Sighash type to be used when producing signatures for this output. */
    public abstract val sighashType: Int?
    /** Signatures as would be pushed to the stack from a scriptSig or witness. */
    public abstract val partialSigs: Map<PublicKey, ByteVector>
    /** Derivation paths used for the signatures. */
    public abstract val derivationPaths: Map<PublicKey, KeyPathWithMaster>
    /** Redeem script for this input (when using p2sh). */
    public abstract val redeemScript: List<ScriptElt>?
    /** Witness script for this input (when using p2wsh). */
    public abstract val witnessScript: List<ScriptElt>?
    /** Fully constructed scriptSig with signatures and any other scripts necessary for the input to pass validation. */
    public abstract val scriptSig: List<ScriptElt>?
    /** Fully constructed scriptWitness with signatures and any other scripts necessary for the input to pass validation. */
    public abstract val scriptWitness: ScriptWitness?
    /** RipeMD160 preimages (e.g. for miniscript hash challenges). */
    public abstract val ripemd160: Set<ByteVector>
    /** Sha256 preimages (e.g. for miniscript hash challenges). */
    public abstract val sha256: Set<ByteVector>
    /** Hash160 preimages (e.g. for miniscript hash challenges). */
    public abstract val hash160: Set<ByteVector>
    /** Hash256 preimages (e.g. for miniscript hash challenges). */
    public abstract val hash256: Set<ByteVector>
    /** taproot keypath signature */
    public abstract val taprootKeySignature: ByteVector?
    /** Derivation paths used for taproot signatures, key is the internal key */
    public abstract val taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath>
    /** Internal key used for taproot signatures */
    public abstract val taprootInternalKey: XonlyPublicKey?
    /** (optional) Unknown global entries. */
    public abstract val unknown: List<DataEntry>
    // @formatter:on

    /**
     * A partially signed input without details about the utxo.
     * More signatures may need to be added before it can be finalized.
     */
    public data class PartiallySignedInputWithoutUtxo(
        override val sighashType: Int?,
        override val derivationPaths: Map<PublicKey, KeyPathWithMaster>,
        override val ripemd160: Set<ByteVector>,
        override val sha256: Set<ByteVector>,
        override val hash160: Set<ByteVector>,
        override val hash256: Set<ByteVector>,
        override val taprootKeySignature: ByteVector?,
        override val taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath>,
        override val taprootInternalKey: XonlyPublicKey?,
        override val unknown: List<DataEntry>,
    ) : Input() {
        override val nonWitnessUtxo: Transaction? = null
        override val witnessUtxo: TxOut? = null
        override val redeemScript: List<ScriptElt>? = null
        override val witnessScript: List<ScriptElt>? = null
        override val partialSigs: Map<PublicKey, ByteVector> = mapOf()
        override val scriptSig: List<ScriptElt>? = null
        override val scriptWitness: ScriptWitness? = null
    }

    /**
     * A fully signed input without details about the utxo.
     * Input finalizers should keep the utxo to allow transaction extractors to verify the final network serialized
     * transaction, but it's not mandatory, so we may not have it available when parsing psbt inputs.
     */
    public data class FinalizedInputWithoutUtxo(
        override val scriptWitness: ScriptWitness?,
        override val scriptSig: List<ScriptElt>?,
        override val ripemd160: Set<ByteVector>,
        override val sha256: Set<ByteVector>,
        override val hash160: Set<ByteVector>,
        override val hash256: Set<ByteVector>,
        override val unknown: List<DataEntry>
    ) : Input() {
        override val nonWitnessUtxo: Transaction? = null
        override val witnessUtxo: TxOut? = null
        override val sighashType: Int? = null
        override val partialSigs: Map<PublicKey, ByteVector> = mapOf()
        override val derivationPaths: Map<PublicKey, KeyPathWithMaster> = mapOf()
        override val taprootKeySignature: ByteVector? = null
        override val taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath> = mapOf()
        override val taprootInternalKey: XonlyPublicKey? = null
        override val redeemScript: List<ScriptElt>? = null
        override val witnessScript: List<ScriptElt>? = null
    }

    /** An input spending a segwit output. */
    public sealed class WitnessInput : Input() {
        public abstract val txOut: TxOut
        public val amount: Satoshi by lazy { txOut.amount }
        override val witnessUtxo: TxOut? by lazy { txOut }

        /** A partially signed segwit input. More signatures may need to be added before it can be finalized. */
        public data class PartiallySignedWitnessInput(
            override val txOut: TxOut,
            override val nonWitnessUtxo: Transaction?,
            override val sighashType: Int?,
            override val partialSigs: Map<PublicKey, ByteVector>,
            override val derivationPaths: Map<PublicKey, KeyPathWithMaster>,
            override val redeemScript: List<ScriptElt>?,
            override val witnessScript: List<ScriptElt>?,
            override val ripemd160: Set<ByteVector>,
            override val sha256: Set<ByteVector>,
            override val hash160: Set<ByteVector>,
            override val hash256: Set<ByteVector>,
            override val taprootKeySignature: ByteVector?,
            override val taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath>,
            override val taprootInternalKey: XonlyPublicKey?,
            override val unknown: List<DataEntry>
        ) : WitnessInput() {
            override val scriptSig: List<ScriptElt>? = null
            override val scriptWitness: ScriptWitness? = null
        }

        /** A fully signed segwit input. */
        public data class FinalizedWitnessInput(
            override val txOut: TxOut,
            override val nonWitnessUtxo: Transaction?,
            override val scriptWitness: ScriptWitness,
            override val scriptSig: List<ScriptElt>?,
            override val ripemd160: Set<ByteVector>,
            override val sha256: Set<ByteVector>,
            override val hash160: Set<ByteVector>,
            override val hash256: Set<ByteVector>,
            override val unknown: List<DataEntry>
        ) : WitnessInput() {
            override val sighashType: Int? = null
            override val partialSigs: Map<PublicKey, ByteVector> = mapOf()
            override val derivationPaths: Map<PublicKey, KeyPathWithMaster> = mapOf()
            override val taprootKeySignature: ByteVector? = null
            override val taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath> = mapOf()
            override val taprootInternalKey: XonlyPublicKey? = null
            override val redeemScript: List<ScriptElt>? = null
            override val witnessScript: List<ScriptElt>? = null
        }
    }

    /** An input spending a non-segwit output. */
    public sealed class NonWitnessInput : Input() {
        public abstract val inputTx: Transaction
        public abstract val outputIndex: Int
        public val amount: Satoshi by lazy { inputTx.txOut[outputIndex].amount }
        override val nonWitnessUtxo: Transaction? by lazy { inputTx }

        // The following fields should only be present for inputs which spend segwit outputs (including P2SH embedded ones).
        override val witnessUtxo: TxOut? = null
        override val witnessScript: List<ScriptElt>? = null
        override val taprootKeySignature: ByteVector? = null
        override val taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath> = mapOf()
        override val taprootInternalKey: XonlyPublicKey? = null

        /** A partially signed non-segwit input. More signatures may need to be added before it can be finalized. */
        public data class PartiallySignedNonWitnessInput(
            override val inputTx: Transaction,
            override val outputIndex: Int,
            override val sighashType: Int?,
            override val partialSigs: Map<PublicKey, ByteVector>,
            override val derivationPaths: Map<PublicKey, KeyPathWithMaster>,
            override val redeemScript: List<ScriptElt>?,
            override val ripemd160: Set<ByteVector>,
            override val sha256: Set<ByteVector>,
            override val hash160: Set<ByteVector>,
            override val hash256: Set<ByteVector>,
            override val unknown: List<DataEntry>
        ) : NonWitnessInput() {
            override val scriptSig: List<ScriptElt>? = null
            override val scriptWitness: ScriptWitness? = null
        }

        /** A fully signed non-segwit input. */
        public data class FinalizedNonWitnessInput(
            override val inputTx: Transaction,
            override val outputIndex: Int,
            override val scriptSig: List<ScriptElt>,
            override val ripemd160: Set<ByteVector>,
            override val sha256: Set<ByteVector>,
            override val hash160: Set<ByteVector>,
            override val hash256: Set<ByteVector>,
            override val unknown: List<DataEntry>
        ) : NonWitnessInput() {
            override val sighashType: Int? = null
            override val partialSigs: Map<PublicKey, ByteVector> = mapOf()
            override val derivationPaths: Map<PublicKey, KeyPathWithMaster> = mapOf()
            override val redeemScript: List<ScriptElt>? = null
            override val witnessScript: List<ScriptElt>? = null
            override val scriptWitness: ScriptWitness? = null
        }
    }
}

/** A PSBT output. A valid PSBT must contain one such output per output of the [[Global.tx]]. */
public sealed class Output {
    // @formatter:off
    /** Redeem script for this output (when using p2sh). */
    public abstract val redeemScript: List<ScriptElt>?
    /** Witness script for this output (when using p2wsh). */
    public abstract val witnessScript: List<ScriptElt>?
    /** Derivation paths used to produce the public keys associated to this output. */
    public abstract val derivationPaths: Map<PublicKey, KeyPathWithMaster>
    /** Internal key used to produce the public key associated to this output. */
    public abstract val taprootInternalKey: XonlyPublicKey?
    /** Taproot Derivation paths used to produce the public keys associated to this output. */
    public abstract val taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath>
    /** (optional) Unknown global entries. */
    public abstract val unknown: List<DataEntry>
    // @formatter:on

    /** A non-segwit output. */
    public data class NonWitnessOutput(
        override val redeemScript: List<ScriptElt>?,
        override val derivationPaths: Map<PublicKey, KeyPathWithMaster>,
        override val unknown: List<DataEntry>
    ) : Output() {
        override val witnessScript: List<ScriptElt>? = null
        override val taprootInternalKey: XonlyPublicKey? = null
        override val taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath> = mapOf()
    }

    /** A segwit output. */
    public data class WitnessOutput(
        override val witnessScript: List<ScriptElt>?,
        override val redeemScript: List<ScriptElt>?,
        override val derivationPaths: Map<PublicKey, KeyPathWithMaster>,
        override val taprootInternalKey: XonlyPublicKey?,
        override val taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath>,
        override val unknown: List<DataEntry>
    ) : Output()

    /** An output for which usage of segwit is currently unknown. */
    public data class UnspecifiedOutput(
        override val derivationPaths: Map<PublicKey, KeyPathWithMaster>,
        override val taprootInternalKey: XonlyPublicKey?,
        override val taprootDerivationPaths: Map<XonlyPublicKey, TaprootBip32DerivationPath>,
        override val unknown: List<DataEntry>
    ) : Output() {
        override val redeemScript: List<ScriptElt>? = null
        override val witnessScript: List<ScriptElt>? = null
    }
}

public sealed class UpdateFailure {
    public data class InvalidInput(val reason: String) : UpdateFailure()
    public data class InvalidNonWitnessUtxo(val reason: String) : UpdateFailure()
    public data class InvalidWitnessUtxo(val reason: String) : UpdateFailure()
    public data class CannotSignInput(val index: Int, val reason: String) : UpdateFailure()
}

public data class SignPsbtResult(val psbt: Psbt, val sig: ByteVector)

public sealed class ParseFailure {
    public object InvalidMagicBytes : ParseFailure()
    public object InvalidSeparator : ParseFailure()
    public object DuplicateKeys : ParseFailure()
    public data class InvalidPsbtVersion(val reason: String) : ParseFailure()
    public data class UnsupportedPsbtVersion(val version: Long) : ParseFailure()
    public data class InvalidGlobalTx(val reason: String) : ParseFailure()
    public object GlobalTxMissing : ParseFailure()
    public data class InvalidExtendedPublicKey(val reason: String) : ParseFailure()
    public data class InvalidTxInput(val reason: String) : ParseFailure()
    public data class InvalidTxOutput(val reason: String) : ParseFailure()
    public object InvalidContent : ParseFailure()
}
