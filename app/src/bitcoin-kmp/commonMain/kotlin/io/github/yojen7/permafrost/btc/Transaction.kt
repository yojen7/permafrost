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

import io.github.yojen7.permafrost.btc.BtcSerializer.Companion.writeScript
import io.github.yojen7.permafrost.btc.BtcSerializer.Companion.writeUInt32
import io.github.yojen7.permafrost.btc.BtcSerializer.Companion.writeUInt64
import io.github.yojen7.permafrost.btc.Protocol.PROTOCOL_VERSION
import io.github.yojen7.permafrost.btc.crypto.Digest
import io.github.yojen7.permafrost.btc.io.ByteArrayOutput
import io.github.yojen7.permafrost.btc.io.Input
import io.github.yojen7.permafrost.btc.io.Output
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic

/**
 * This is the double hash of a transaction serialized without witness data.
 * Note that this is confusingly called `txid` in some context (e.g. in lightning messages).
 */
public data class TxHash(@JvmField val value: ByteVector32) {
    public constructor(hash: ByteArray) : this(hash.byteVector32())
    public constructor(hash: String) : this(ByteVector32(hash))
    public constructor(txid: TxId) : this(txid.value.reversed())

    override fun toString(): String = value.toString()
}

/**
 * This contains the same data as [TxHash], but encoded with the opposite endianness.
 * Some explorers and bitcoin RPCs use this encoding for their inputs.
 */
public data class TxId(@JvmField val value: ByteVector32) {
    public constructor(txid: ByteArray) : this(txid.byteVector32())
    public constructor(txid: String) : this(ByteVector32(txid))
    public constructor(hash: TxHash) : this(hash.value.reversed())

    override fun toString(): String = value.toString()
}

/**
 * An OutPoint is a reference to a specific output in a specific transaction.
 *
 * @param hash  sha256(sha256(tx)) where tx is the transaction we want to refer to.
 * @param index index of the output in tx that we want to refer to.
 */
public data class OutPoint(@JvmField val hash: TxHash, @JvmField val index: Long) : BtcSerializable<OutPoint> {
    public constructor(tx: Transaction, index: Long) : this(tx.hash, index)
    public constructor(txid: TxId, index: Long) : this(TxHash(txid), index)

    init {
        // The genesis block contains inputs with index = -1, so we cannot require it to be >= 0
        require(index >= -1)
    }

    @JvmField
    public val txid: TxId = TxId(hash)

    public val isCoinbase: Boolean get() = isCoinbase(this)

    public val isNull: Boolean get() = isNull(this)

    override fun toString(): String = "$txid:$index"

    public companion object : BtcSerializer<OutPoint>() {
        @JvmStatic
        override fun read(input: Input, protocolVersion: Long): OutPoint = OutPoint(TxHash(hash(input)), uint32(input).toLong())

        @JvmStatic
        override fun read(input: ByteArray): OutPoint {
            return super.read(input)
        }

        @JvmStatic
        override fun write(message: OutPoint, out: Output, protocolVersion: Long) {
            out.write(message.hash.value)
            writeUInt32(message.index.toUInt(), out)
        }

        @JvmStatic
        override fun write(message: OutPoint): ByteArray {
            return super.write(message)
        }

        @JvmStatic
        public fun isCoinbase(input: OutPoint): Boolean = input.index == 0xffffffffL && input.hash.value == ByteVector32.Zeroes

        @JvmStatic
        public fun isNull(input: OutPoint): Boolean = isCoinbase(input)
    }

    override fun serializer(): BtcSerializer<OutPoint> = OutPoint
}

public data class ScriptWitness(@JvmField val stack: List<ByteVector>) : BtcSerializable<ScriptWitness> {
    public constructor() : this(listOf())

    public fun isNull(): Boolean = stack.isEmpty()

    public fun isNotNull(): Boolean = !isNull()

    public fun push(item: ByteVector): ScriptWitness = this.copy(stack = this.stack + item)

    public fun push(item: ByteArray): ScriptWitness = push(ByteVector(item))

    public fun push(script: List<ScriptElt>): ScriptWitness = push(Script.write(script))

    public fun last(): ByteVector = stack.last()

    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
    public companion object : BtcSerializer<ScriptWitness>() {
        public val empty: ScriptWitness = ScriptWitness(listOf())

        @JvmStatic
        override fun read(input: Input, protocolVersion: Long): ScriptWitness {
            return ScriptWitness(
                readCollection(
                    input,
                    { i, _ -> script(i).byteVector() },
                    null,
                    protocolVersion
                )
            )
        }

        @JvmStatic
        override fun write(t: ScriptWitness, out: Output, protocolVersion: Long) {
            writeCollection(t.stack, out, { b, o, _ -> writeScript(b, o) }, protocolVersion)
        }
    }

    override fun serializer(): BtcSerializer<ScriptWitness> = ScriptWitness
}

/**
 * Transaction input
 *
 * @param outPoint        Previous output transaction reference
 * @param signatureScript Signature script which should match the public key script of the output that we want to spend
 * @param sequence        Transaction version as defined by the sender. Intended for "replacement" of transactions when
 *                        information is updated before inclusion into a block. Repurposed for OP_CSV (see BIPs 68 & 112)
 * @param witness         Transaction witness (i.e. what is in sig script for standard transactions).
 */
public data class TxIn(
    @JvmField val outPoint: OutPoint,
    @JvmField val signatureScript: ByteVector,
    @JvmField val sequence: Long,
    @JvmField val witness: ScriptWitness = ScriptWitness.empty
) : BtcSerializable<TxIn> {

    public constructor(outPoint: OutPoint, signatureScript: ByteArray, sequence: Long) : this(outPoint, signatureScript.byteVector(), sequence)

    public constructor(outPoint: OutPoint, sequence: Long) : this(outPoint, ByteVector.empty, sequence)

    public constructor(outPoint: OutPoint, signatureScript: List<ScriptElt>, sequence: Long) : this(outPoint, Script.write(signatureScript), sequence)

    public val isFinal: Boolean get() = sequence == SEQUENCE_FINAL

    public val hasWitness: Boolean get() = witness.isNotNull()

    public fun updateSignatureScript(signatureScript: ByteVector): TxIn = this.copy(signatureScript = signatureScript)

    public fun updateSignatureScript(signatureScript: ByteArray): TxIn = this.copy(signatureScript = ByteVector(signatureScript))

    public fun updateWitness(witness: ScriptWitness): TxIn = this.copy(witness = witness)

    public fun weight(): Int = weight(this)

    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
    public companion object : BtcSerializer<TxIn>() {
        /* Setting nSequence to this value for every input in a transaction disables nLockTime. */
        public const val SEQUENCE_FINAL: Long = 0xffffffffL

        /* Below flags apply in the context of BIP 68*/
        /* If this flag set, CTxIn::nSequence is NOT interpreted as a relative lock-time. */
        public const val SEQUENCE_LOCKTIME_DISABLE_FLAG: Long = (1L shl 31)

        /* If CTxIn::nSequence encodes a relative lock-time and this flag
         * is set, the relative lock-time has units of 512 seconds,
         * otherwise it specifies blocks with a granularity of 1. */
        public const val SEQUENCE_LOCKTIME_TYPE_FLAG: Long = (1L shl 22)

        /* If CTxIn::nSequence encodes a relative lock-time, this mask is
         * applied to extract that lock-time from the sequence field. */
        public const val SEQUENCE_LOCKTIME_MASK: Long = 0x0000ffffL

        /* In order to use the same number of bits to encode roughly the
         * same wall-clock duration, and because blocks are naturally
         * limited to occur every 600s on average, the minimum granularity
         * for time-based relative lock-time is fixed at 512 seconds.
         * Converting from CTxIn::nSequence to seconds is performed by
         * multiplying by 512 = 2^9, or equivalently shifting up by
         * 9 bits. */
        public const val SEQUENCE_LOCKTIME_GRANULARITY: Long = 9L

        @JvmStatic
        override fun read(input: Input, protocolVersion: Long): TxIn = TxIn(
            outPoint = OutPoint.read(input),
            signatureScript = script(input),
            sequence = uint32(input).toLong()
        )

        @JvmStatic
        override fun write(message: TxIn, out: Output, protocolVersion: Long) {
            OutPoint.write(message.outPoint, out)
            writeScript(message.signatureScript, out)
            writeUInt32(message.sequence.toUInt(), out)
        }

        @JvmStatic
        override fun validate(input: TxIn) {
            require(input.signatureScript.size() <= Script.MAX_SCRIPT_ELEMENT_SIZE) { "signature script is ${input.signatureScript.size()} bytes, limit is $Script.MaxScriptElementSize bytes" }
        }

        @JvmStatic
        public fun coinbase(script: ByteArray): TxIn {
            require(script.size in 2..100) { "coinbase script length must be between 2 and 100" }
            return TxIn(OutPoint(TxHash(ByteArray(32)), 0xffffffffL), script, sequence = 0xffffffffL)
        }

        @JvmStatic
        public fun coinbase(script: List<ScriptElt>): TxIn = coinbase(Script.write(script))

        @JvmStatic
        public fun weight(txIn: TxIn, protocolVersion: Long = PROTOCOL_VERSION): Int {
            // Note that the write function doesn't serialize witness data, so we count it separately.
            val witnessWeight = if (txIn.hasWitness) ScriptWitness.write(txIn.witness, protocolVersion).size else 0
            return 4 * write(txIn).size + witnessWeight
        }
    }

    override fun serializer(): BtcSerializer<TxIn> = TxIn
}

public data class TxOut(@JvmField val amount: Satoshi, @JvmField val publicKeyScript: ByteVector) : BtcSerializable<TxOut> {

    public constructor(amount: Satoshi, publicKeyScript: ByteArray) : this(amount, publicKeyScript.byteVector())

    public constructor(amount: Satoshi, publicKeyScript: List<ScriptElt>) : this(amount, Script.write(publicKeyScript).byteVector())

    public fun updateAmount(newAmount: Satoshi): TxOut = this.copy(amount = newAmount)

    public fun updatePublicKeyScript(input: ByteVector): TxOut = this.copy(publicKeyScript = input)

    public fun updatePublicKeyScript(input: ByteArray): TxOut = updatePublicKeyScript(input.byteVector())

    public fun updatePublicKeyScript(input: List<ScriptElt>): TxOut = updatePublicKeyScript(Script.write(input))

    public fun totalSize(): Int = totalSize(this)

    public fun weight(): Int = weight(this)

    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
    public companion object : BtcSerializer<TxOut>() {
        @JvmStatic
        override fun write(t: TxOut, out: Output, protocolVersion: Long) {
            writeUInt64(t.amount.toLong().toULong(), out)
            writeScript(t.publicKeyScript, out)
        }

        @JvmStatic
        override fun write(message: TxOut): ByteArray {
            return super.write(message)
        }

        @JvmStatic
        override fun read(input: Input, protocolVersion: Long): TxOut =
            TxOut(uint64(input).toLong().toSatoshi(), script(input))

        @JvmStatic
        override fun read(input: ByteArray): TxOut {
            return super.read(input)
        }

        @JvmStatic
        override fun validate(t: TxOut) {
            require(t.amount in Satoshi(0L)..Satoshi.MAX_MONEY) { "invalid txout amount: ${t.amount}" }
            require(t.publicKeyScript.size() < Script.MAX_SCRIPT_ELEMENT_SIZE) { "public key script is ${t.publicKeyScript.size()} bytes, limit is ${Script.MAX_SCRIPT_ELEMENT_SIZE} bytes" }
        }

        @JvmStatic
        public fun totalSize(txOut: TxOut, protocolVersion: Long = PROTOCOL_VERSION): Int = write(txOut, protocolVersion).size

        @JvmStatic
        public fun weight(txOut: TxOut, protocolVersion: Long = PROTOCOL_VERSION): Int = 4 * totalSize(txOut, protocolVersion)
    }

    override fun serializer(): BtcSerializer<TxOut> = TxOut
}


public data class Transaction(
    @JvmField val version: Long,
    @JvmField val txIn: List<TxIn>,
    @JvmField val txOut: List<TxOut>,
    @JvmField val lockTime: Long
) : BtcSerializable<Transaction> {

    // the following hashes are used in the computation of the hash that is signed when a specific input is signed
    // they are independent of the input being signed and can be computed only once, and only when needed
    // each lazy values adds a memory overhead of a few dozen bytes for the "by lazy" delegate, plus 32 bytes once it has been initialized
    private val hashPrevOut: ByteArray by lazy {
        Crypto.sha256(prevoutsSha256)
    }

    private val hashSequence: ByteArray by lazy {
        Crypto.sha256(sequencesSha256)
    }

    private val hashOutputs: ByteArray by lazy {
        Crypto.sha256(outputsSha256)
    }

    internal val prevoutsSha256: ByteArray by lazy {
        val sha256 = Digest.sha256()
        txIn.forEach {
            val buffer = OutPoint.write(it.outPoint, PROTOCOL_VERSION)
            sha256.update(buffer, 0, buffer.size)
        }
        val result = ByteArray(32)
        sha256.doFinal(result, 0)
        result
    }

    internal val sequencesSha256: ByteArray by lazy {
        val sha256 = Digest.sha256()
        txIn.forEach {
            val buffer = writeUInt32(it.sequence.toUInt())
            sha256.update(buffer, 0, buffer.size)
        }
        val result = ByteArray(32)
        sha256.doFinal(result, 0)
        result
    }

    internal val outputsSha256: ByteArray by lazy {
        val sha256 = Digest.sha256()
        txOut.forEach {
            val buffer = TxOut.write(it, PROTOCOL_VERSION)
            sha256.update(buffer, 0, buffer.size)
        }
        val result = ByteArray(32)
        sha256.doFinal(result, 0)
        result
    }

    public val hasWitness: Boolean get() = txIn.any { it.hasWitness }

    public val hash: TxHash by lazy { TxHash(Crypto.hash256(write(this, SERIALIZE_TRANSACTION_NO_WITNESS))) }

    public val txid: TxId by lazy { TxId(hash) }

    /**
     * @param i         index of the tx input to update
     * @param sigScript new signature script
     * @return a new transaction that is of copy of this one but where the signature script of the ith input has been replaced by sigscript
     */
    public fun updateSigScript(i: Int, sigScript: ByteArray): Transaction {
        return this.copy(txIn = txIn.updated(i, txIn[i].copy(signatureScript = sigScript.byteVector())))
    }

    /**
     * @param i         index of the tx input to update
     * @param sigScript new signature script
     * @return a new transaction that is of copy of this one but where the signature script of the ith input has been replaced by sigscript
     */
    public fun updateSigScript(i: Int, sigScript: List<ScriptElt>): Transaction = updateSigScript(i, Script.write(sigScript))

    public fun updateWitness(i: Int, witness: ScriptWitness): Transaction {
        return this.copy(txIn = txIn.updated(i, txIn[i].copy(witness = witness)))
    }

    public fun updateWitnesses(witnesses: List<ScriptWitness>): Transaction {
        require(witnesses.count() == txIn.count())
        return this.copy(txIn = txIn.zip(witnesses) { input, w -> input.copy(witness = w) })
    }

    public fun updateInputs(inputs: List<TxIn>): Transaction = this.copy(txIn = inputs)

    public fun addInput(input: TxIn): Transaction = this.copy(txIn = this.txIn + input)

    public fun updateOutputs(outputs: List<TxOut>): Transaction = this.copy(txOut = outputs)

    public fun addOutput(output: TxOut): Transaction = this.copy(txOut = this.txOut + output)

    /**
     * @return the total size of the transaction without witness data
     */
    public fun baseSize(protocolVersion: Long): Int = write(this, protocolVersion or SERIALIZE_TRANSACTION_NO_WITNESS).size

    /**
     * @return the total size of the transaction without witness data
     */
    public fun baseSize(): Int = baseSize(PROTOCOL_VERSION)

    /**
     * @return the total size of the transaction with witness data, if any
     */
    public fun totalSize(protocolVersion: Long): Int = write(this, protocolVersion).size

    /**
     * @return the total size of the transaction with witness data, if any
     */
    public fun totalSize(): Int = totalSize(PROTOCOL_VERSION)

    /**
     * @return the weight of the transaction (witness data uses 1 weight unit, while non-witness data uses 4 weight units)
     */
    public fun weight(protocolVersion: Long): Int {
        // Witness data uses 1 weight unit, while non-witness data uses 4 weight units.
        // We thus serialize once with witness data and 3 times without witness data.
        return totalSize(protocolVersion) + 3 * baseSize(protocolVersion)
    }

    public fun weight(): Int = weight(PROTOCOL_VERSION)

    /**
     * @return true if this is coibase transaction
     */
    public fun isCoinbase(): Boolean = txIn.count() == 1 && txIn.first().outPoint.isCoinbase


    /**
     * prepare a transaction for signing a specific input
     *
     * @param inputIndex           index of the tx input that is being processed
     * @param previousOutputScript public key script of the output claimed by this tx input
     * @param sighashType          signature hash type
     * @return a new transaction with proper inputs and outputs according to SIGHASH_TYPE rules
     */

    /**
     * hash a tx for signing
     *
     * @param inputIndex           index of the tx input that is being processed
     * @param previousOutputScript public key script of the output claimed by this tx input
     * @param sighashType          signature hash type
     * @param amount               amount of the output claimed by this input
     * @return a hash which can be used to sign the referenced tx input
     */
    public fun hashForSigning(inputIndex: Int, previousOutputScript: ByteArray, sighashType: Int, amount: Satoshi, signatureVersion: Int): ByteArray {
        when (signatureVersion) {
            SigVersion.SIGVERSION_WITNESS_V0 -> {
                val hashPrevOut = if (!SigHash.isAnyoneCanPay(sighashType)) {
                    this.hashPrevOut
                } else ByteArray(32)

                val hashSequence = if (!SigHash.isAnyoneCanPay(sighashType) && !SigHash.isHashSingle(sighashType) && !SigHash.isHashNone(sighashType)) {
                    this.hashSequence
                } else ByteArray(32)

                val hashOutputs = if (!SigHash.isHashSingle(sighashType) && !SigHash.isHashNone(sighashType)) {
                    this.hashOutputs
                } else if (SigHash.isHashSingle(sighashType) && inputIndex < txOut.count()) {
                    Crypto.hash256(TxOut.write(txOut[inputIndex], PROTOCOL_VERSION))
                } else ByteArray(32)

                val out = ByteArrayOutput()
                writeUInt32(version.toUInt(), out)
                out.write(hashPrevOut)
                out.write(hashSequence)
                out.write(OutPoint.write(txIn.elementAt(inputIndex).outPoint, PROTOCOL_VERSION))
                writeScript(previousOutputScript, out)
                writeUInt64(amount.toULong(), out)
                writeUInt32(txIn[inputIndex].sequence.toUInt(), out)
                out.write(hashOutputs)
                writeUInt32(lockTime.toUInt(), out)
                writeUInt32(sighashType.toUInt(), out)
                val preimage = out.toByteArray()
                return Crypto.hash256(preimage)
            }

            else -> throw IllegalArgumentException("only witness v0 signatures are supported")
        }
    }

    /**
     * hash a tx for signing
     *
     * @param inputIndex           index of the tx input that is being processed
     * @param previousOutputScript public key script of the output claimed by this tx input
     * @param sighashType          signature hash type
     * @param amount               amount of the output claimed by this input
     * @return a hash which can be used to sign the referenced tx input
     */
    public fun hashForSigning(inputIndex: Int, previousOutputScript: List<ScriptElt>, sighashType: Int, amount: Satoshi, signatureVersion: Int): ByteArray =
        hashForSigning(inputIndex, Script.write(previousOutputScript), sighashType, amount, signatureVersion)

    /**
     * sign a tx input
     *
     * @param inputIndex           index of the tx input that is being processed
     * @param previousOutputScript public key script of the output claimed by this tx input
     * @param sighashType          signature hash type, which will be appended to the signature
     * @param amount               amount of the output claimed by this tx input
     * @param signatureVersion     signature version (1: segwit, 0: pre-segwit)
     * @param privateKey           private key
     * @return the ECDSA signature (in compact 64 bytes format) of this tx for this specific tx input
     */
    public fun signInputCompact(inputIndex: Int, previousOutputScript: ByteArray, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteVector64 {
        val hash = hashForSigning(inputIndex, previousOutputScript, sighashType, amount, signatureVersion)
        val sig = Crypto.sign(hash, privateKey)
        return sig
    }

    /**
     * sign a tx input
     *
     * @param inputIndex           index of the tx input that is being processed
     * @param previousOutputScript public key script of the output claimed by this tx input
     * @param sighashType          signature hash type, which will be appended to the signature
     * @param amount               amount of the output claimed by this tx input
     * @param signatureVersion     signature version (1: segwit, 0: pre-segwit)
     * @param privateKey           private key
     * @return the ECDSA signature (in compact 64 bytes format) of this tx for this specific tx input
     */
    public fun signInputCompact(inputIndex: Int, previousOutputScript: ByteVector, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteVector64 =
        signInputCompact(inputIndex, previousOutputScript.toByteArray(), sighashType, amount, signatureVersion, privateKey)

    /**
     * sign a tx input
     *
     * @param inputIndex           index of the tx input that is being processed
     * @param previousOutputScript public key script of the output claimed by this tx input
     * @param sighashType          signature hash type, which will be appended to the signature
     * @param amount               amount of the output claimed by this tx input
     * @param signatureVersion     signature version (1: segwit, 0: pre-segwit)
     * @param privateKey           private key
     * @return the ECDSA signature (in compact 64 bytes format) of this tx for this specific tx input
     */
    public fun signInputCompact(inputIndex: Int, previousOutputScript: List<ScriptElt>, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteVector64 =
        signInputCompact(inputIndex, Script.write(previousOutputScript), sighashType, amount, signatureVersion, privateKey)

    /**
     * sign a tx input
     *
     * @param inputIndex           index of the tx input that is being processed
     * @param previousOutputScript public key script of the output claimed by this tx input
     * @param sighashType          signature hash type, which will be appended to the signature
     * @param amount               amount of the output claimed by this tx input
     * @param signatureVersion     signature version (1: segwit, 0: pre-segwit)
     * @param privateKey           private key
     * @return the encoded (in DER format followed by sighash byte) ECDSA signature of this tx for this specific tx input
     */
    public fun signInput(inputIndex: Int, previousOutputScript: ByteArray, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteArray {
        val sig = signInputCompact(inputIndex, previousOutputScript, sighashType, amount, signatureVersion, privateKey)
        return encodeWitnessEcdsaSig(sig, sighashType)
    }

    public fun signInput(inputIndex: Int, previousOutputScript: ByteVector, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteArray =
        signInput(inputIndex, previousOutputScript.toByteArray(), sighashType, amount, signatureVersion, privateKey)

    /**
     * sign a tx input
     *
     * @param inputIndex           index of the tx input that is being processed
     * @param previousOutputScript public key script of the output claimed by this tx input
     * @param sighashType          signature hash type, which will be appended to the signature
     * @param amount               amount of the output claimed by this tx input
     * @param signatureVersion     signature version (1: segwit, 0: pre-segwit)
     * @param privateKey           private key
     * @return the encoded (in DER format followed by sighash byte) ECDSA signature of this tx for this specific tx input
     */
    public fun signInput(inputIndex: Int, previousOutputScript: List<ScriptElt>, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteArray =
        signInput(inputIndex, Script.write(previousOutputScript), sighashType, amount, signatureVersion, privateKey)

    /**
     *
     * @param inputIndex           index of the tx input that is being processed
     * @param previousOutputScript public key script of the output claimed by this tx input
     * @param sighashType          signature hash type, which will be appended to the signature
     * @param privateKey           private key
     * @return the encoded (in DER format followed by sighash byte) ECDSA signature of this tx for this specific tx input
     */


    override fun toString(): String {
        return Hex.encode(write(this))
    }

    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE", "DEPRECATION")
    public companion object : BtcSerializer<Transaction>() {
        public const val SERIALIZE_TRANSACTION_NO_WITNESS: Long = 0x40000000L

        // if lockTime >= LOCKTIME_THRESHOLD it is a unix timestamp otherwise it is a block height
        public const val LOCKTIME_THRESHOLD: Long = 500000000L

        /**
         * @param version protocol version (and NOT transaction version !)
         * @return true if protocol version specifies that witness data is to be serialized
         */
        @JvmStatic
        public fun serializeTxWitness(version: Long): Boolean = (version and SERIALIZE_TRANSACTION_NO_WITNESS) == 0L

        @JvmStatic
        override fun write(tx: Transaction, out: Output, protocolVersion: Long) {
            if (serializeTxWitness(protocolVersion) && tx.hasWitness) {
                writeUInt32(tx.version.toUInt(), out)
                writeUInt8(0x00u, out)
                writeUInt8(0x01u, out)
                writeCollection(tx.txIn, out, TxIn, protocolVersion)
                writeCollection(tx.txOut, out, TxOut, protocolVersion)
                tx.txIn.forEach { ScriptWitness.write(it.witness, out, protocolVersion) }
                writeUInt32(tx.lockTime.toUInt(), out)
            } else {
                writeUInt32(tx.version.toUInt(), out)
                writeCollection(tx.txIn, out, TxIn, protocolVersion)
                writeCollection(tx.txOut, out, TxOut, protocolVersion)
                writeUInt32(tx.lockTime.toUInt(), out)
            }
        }

        @JvmStatic
        override fun write(message: Transaction): ByteArray = super.write(message)

        @JvmStatic
        override fun read(input: Input, protocolVersion: Long): Transaction {
            val version = uint32(input).toLong()
            var inputs = readCollection(input, TxIn, protocolVersion)
            var outputs = listOf<TxOut>()
            var flags = 0
            if (inputs.isEmpty() && serializeTxWitness(protocolVersion)) {
                /* We read a dummy or an empty vin. */
                flags = uint8(input).toInt()
                if (flags != 0) {
                    inputs = readCollection(input, TxIn, protocolVersion)
                    outputs = readCollection(input, TxOut, protocolVersion)
                }
            } else {
                /* We read a non-empty vin. Assume a normal vout follows. */
                outputs = readCollection(input, TxOut, protocolVersion)
            }
            if ((flags and 1) != 0 && serializeTxWitness(protocolVersion)) {
                /* The witness flag is present, and we support witnesses. */
                flags = flags xor 1
                inputs = inputs.map { it.copy(witness = ScriptWitness.read(input, protocolVersion)) }
                require(inputs.any { it.hasWitness }) { "Superfluous witness record" }
            }
            require(flags == 0) { "Unknown transaction optional data" }
            val lockTime = uint32(input).toLong()
            return Transaction(version, inputs, outputs, lockTime)
        }

        @JvmStatic
        override fun read(input: String): Transaction {
            return super.read(input)
        }

        @JvmStatic
        override fun read(input: ByteArray): Transaction {
            return super.read(input)
        }

        @JvmStatic
        override fun validate(input: Transaction) {
            require(input.txIn.isNotEmpty()) { "input list cannot be empty" }
            require(input.txOut.isNotEmpty()) { "output list cannot be empty" }
            // require(Transaction.write(input).size <= Bitcoin.MaxBlockSize)
            // require(input.txOut.map { it.amount }.sum().toLong() <= Bitcoin.MaxMoney) { "sum of outputs amount is invalid" }
            input.txIn.forEach { TxIn.validate(it) }
            input.txOut.forEach { TxOut.validate(it) }
            val outPoints = input.txIn.map { it.outPoint }
            require(outPoints.count() == outPoints.toSet().size) { "duplicate inputs" }
            if (input.isCoinbase()) {
                require(input.txIn.first().signatureScript.size() >= 2) { "coinbase script size" }
                require(input.txIn.first().signatureScript.size() <= 100) { "coinbase script size" }
            } else {
                require(input.txIn.all { !OutPoint.isCoinbase(it.outPoint) }) { "prevout is null" }
            }
        }




        /**
         * @param sig ECDSA signature in compact format
         * @param sighashType signature hash type, which will be appended to the signature
         * @return an ECDSA signature in the format used in transaction witnesses and scripts: DER encoded followed by a sighash byte
         */
        @JvmStatic
        public fun encodeWitnessEcdsaSig(sig: ByteVector64, sighashType: Int): ByteArray {
            return Secp256k1.compact2der(sig.toByteArray()) + sighashType.toByte()
        }

    }

    override fun serializer(): BtcSerializer<Transaction> = Transaction
}
