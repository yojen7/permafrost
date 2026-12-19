// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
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

public data class OutPoint(@JvmField val hash: TxHash, @JvmField val index: Long) {
    public constructor(tx: Transaction, index: Long) : this(tx.hash, index)
    public constructor(txid: TxId, index: Long) : this(TxHash(txid), index)

    init {
        // The genesis block contains inputs with index = -1, so we cannot require it to be >= 0
        require(index >= -1)
    }

    @JvmField
    public val txid: TxId = TxId(hash)

    public val isCoinbase: Boolean get() = isCoinbase(this)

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
    }
}

public data class ScriptWitness(@JvmField val stack: List<ByteVector>) {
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
}

/** [TxIn.sequence] is repurposed for relative lock-time by OP_CSV (BIPs 68 & 112). */
public data class TxIn(
    @JvmField val outPoint: OutPoint,
    @JvmField val signatureScript: ByteVector,
    @JvmField val sequence: Long,
    @JvmField val witness: ScriptWitness = ScriptWitness.empty
) {

    public constructor(outPoint: OutPoint, signatureScript: ByteArray, sequence: Long) : this(outPoint, signatureScript.byteVector(), sequence)

    public constructor(outPoint: OutPoint, sequence: Long) : this(outPoint, ByteVector.empty, sequence)

    public constructor(outPoint: OutPoint, signatureScript: List<ScriptElt>, sequence: Long) : this(outPoint, Script.write(signatureScript), sequence)

    public val hasWitness: Boolean get() = witness.isNotNull()

    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
    public companion object : BtcSerializer<TxIn>() {
        /* Setting nSequence to this value for every input in a transaction disables nLockTime. */
        public const val SEQUENCE_FINAL: Long = 0xffffffffL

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
    }
}

public data class TxOut(@JvmField val amount: Satoshi, @JvmField val publicKeyScript: ByteVector) {

    public constructor(amount: Satoshi, publicKeyScript: ByteArray) : this(amount, publicKeyScript.byteVector())

    public constructor(amount: Satoshi, publicKeyScript: List<ScriptElt>) : this(amount, Script.write(publicKeyScript).byteVector())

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
    }
}

public data class Transaction(
    @JvmField val version: Long,
    @JvmField val txIn: List<TxIn>,
    @JvmField val txOut: List<TxOut>,
    @JvmField val lockTime: Long
) {

    // the following hashes are used in the computation of the hash that is signed when a specific input is signed
    // they are independent of the input being signed and can be computed only once, and only when needed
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

    public fun isCoinbase(): Boolean = txIn.count() == 1 && txIn.first().outPoint.isCoinbase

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

    public fun hashForSigning(inputIndex: Int, previousOutputScript: List<ScriptElt>, sighashType: Int, amount: Satoshi, signatureVersion: Int): ByteArray =
        hashForSigning(inputIndex, Script.write(previousOutputScript), sighashType, amount, signatureVersion)

    /** Returns the ECDSA signature in compact 64-byte format. [signatureVersion]: 1 segwit, 0 pre-segwit. */
    public fun signInputCompact(inputIndex: Int, previousOutputScript: ByteArray, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteVector64 {
        val hash = hashForSigning(inputIndex, previousOutputScript, sighashType, amount, signatureVersion)
        val sig = Crypto.sign(hash, privateKey)
        return sig
    }

    public fun signInputCompact(inputIndex: Int, previousOutputScript: List<ScriptElt>, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteVector64 =
        signInputCompact(inputIndex, Script.write(previousOutputScript), sighashType, amount, signatureVersion, privateKey)

    /** Returns the DER-encoded ECDSA signature followed by the sighash byte. */
    public fun signInput(inputIndex: Int, previousOutputScript: ByteArray, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteArray {
        val sig = signInputCompact(inputIndex, previousOutputScript, sighashType, amount, signatureVersion, privateKey)
        return encodeWitnessEcdsaSig(sig, sighashType)
    }

    public fun signInput(inputIndex: Int, previousOutputScript: List<ScriptElt>, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteArray =
        signInput(inputIndex, Script.write(previousOutputScript), sighashType, amount, signatureVersion, privateKey)

    override fun toString(): String {
        return Hex.encode(write(this))
    }

    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE", "DEPRECATION")
    public companion object : BtcSerializer<Transaction>() {
        public const val SERIALIZE_TRANSACTION_NO_WITNESS: Long = 0x40000000L

        // if lockTime >= LOCKTIME_THRESHOLD it is a unix timestamp otherwise it is a block height
        public const val LOCKTIME_THRESHOLD: Long = 500000000L

        /** [version] is the protocol version, not the transaction version. */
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

        /** [sig] is in compact format; returns it DER-encoded followed by the sighash byte. */
        @JvmStatic
        public fun encodeWitnessEcdsaSig(sig: ByteVector64, sighashType: Int): ByteArray {
            return Secp256k1.compact2der(sig.toByteArray()) + sighashType.toByte()
        }

    }
}
