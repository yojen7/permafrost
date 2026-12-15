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

/**
 * Outputs spent by a transaction, in input order. The BIP 341 hashes that commit to all of them
 * are computed at most once, when first needed. Build one and reuse it to sign or verify several inputs.
 */
public class SpentOutputs(outputs: List<TxOut>) {
    public val outputs: List<TxOut> = outputs.toList()
    internal val amountsSha256: ByteArray by lazy { amountsSha256(this.outputs) }
    internal val scriptPubkeysSha256: ByteArray by lazy { scriptPubkeysSha256(this.outputs) }

    public val size: Int get() = this.outputs.size
    public operator fun get(index: Int): TxOut = this.outputs[index]
}

    internal fun Transaction.transactionData(inputs: SpentOutputs, sighashType: Int): ByteArray {
        val out = ByteArrayOutput()
        writeUInt32(version.toUInt(), out)
        writeUInt32(lockTime.toUInt(), out)
        val inputType = sighashType and SigHash.SIGHASH_INPUT_MASK
        if (inputType != SigHash.SIGHASH_ANYONECANPAY) {
            out.write(this.prevoutsSha256)
            out.write(inputs.amountsSha256)
            out.write(inputs.scriptPubkeysSha256)
            out.write(this.sequencesSha256)
        }
        val outputType = if (sighashType == SigHash.SIGHASH_DEFAULT) SigHash.SIGHASH_ALL else sighashType and SigHash.SIGHASH_OUTPUT_MASK
        if (outputType == SigHash.SIGHASH_ALL) {
            out.write(this.outputsSha256)
        }
        return out.toByteArray()
    }

    public fun Transaction.prepareForSigning(inputIndex: Int, previousOutputScript: ByteArray, sighashType: Int): Transaction {
        val filteredScript = Script.write(Script.parse(previousOutputScript).filterNot { it == OP_CODESEPARATOR })

        fun removeSignatureScript(txin: TxIn): TxIn = txin.copy(signatureScript = ByteVector.empty)

        fun removeAllSignatureScripts(tx: Transaction): Transaction =
            tx.copy(txIn = tx.txIn.map { removeSignatureScript(it) })

        fun updateSignatureScript(tx: Transaction, index: Int, script: ByteArray): Transaction =
            tx.updateSigScript(index, script)

        fun resetSequence(txins: List<TxIn>, inputIndex: Int): List<TxIn> {
            val result = txins.toMutableList()
            for (i in 0..result.lastIndex) {
                if (i != inputIndex) result[i] = result[i].copy(sequence = 0L)
            }
            return result.toList()
        }

        val tx1 = removeAllSignatureScripts(this)
        val tx2 = updateSignatureScript(tx1, inputIndex, filteredScript)
        val tx3 = when {
            SigHash.isHashNone(sighashType) -> {
                // hash none: remove all outputs
                val inputs = resetSequence(tx2.txIn, inputIndex)
                tx2.copy(txIn = inputs, txOut = listOf())
            }

            SigHash.isHashSingle(sighashType) -> {
                // hash single: remove all outputs but the one that we are trying to claim
                val inputs = resetSequence(tx2.txIn, inputIndex)
                val outputs = mutableListOf<TxOut>()
                for (i in 0..inputIndex) {
                    outputs += if (i == inputIndex) tx2.txOut[inputIndex] else TxOut((-1L).toSatoshi(), ByteArray(0))
                }
                tx2.copy(txIn = inputs, txOut = outputs.toList())
            }

            else -> tx2
        }

        val tx4 = if (SigHash.isAnyoneCanPay(sighashType)) tx3.copy(txIn = listOf(tx3.txIn[inputIndex])) else tx3
        return tx4
    }

    /**
     * hash a tx for signing (pre-segwit)
     *
     * @param inputIndex           index of the tx input that is being processed
     * @param previousOutputScript public key script of the output claimed by this tx input
     * @param sighashType          signature hash type
     * @return a hash which can be used to sign the referenced tx input
     */
    public fun Transaction.hashForSigning(inputIndex: Int, previousOutputScript: ByteArray, sighashType: Int): ByteArray {
        return if (SigHash.isHashSingle(sighashType) && inputIndex >= txOut.count()) {
            ByteVector32.One.toByteArray()
        } else {
            val txCopy = prepareForSigning(inputIndex, previousOutputScript, sighashType)
            Crypto.hash256(Transaction.write(txCopy, Transaction.SERIALIZE_TRANSACTION_NO_WITNESS) + writeUInt32(sighashType.toUInt()))
        }
    }

    /**
     * This methods uses a SpentOutputs instance that will lazily compute previous outputs hashes once, which is more efficient if you have many inputs to sign.
     * @param inputIndex index of the transaction input being signed
     * @param inputs UTXOs spent by this transaction
     * @param sighashType signature hash type
     * @param sigVersion signature version
     * @param tapleaf when spending a tapscript, the hash of the corresponding script leaf must be provided
     * @param annex (optional) taproot annex
     */
    public fun Transaction.hashForSigningSchnorr(
        inputIndex: Int,
        inputs: SpentOutputs,
        sighashType: Int,
        sigVersion: Int,
        tapleaf: ByteVector32? = null,
        annex: ByteVector? = null,
        codeSeparatorPos: Long? = null,
    ): ByteVector32 {
        val out = ByteArrayOutput()
        out.write(0)
        require(sighashType <= 0x03 || (sighashType in 0x81..0x83))

        out.write(sighashType)
        val txData = transactionData(inputs, sighashType)
        out.write(txData)
        val (extFlag, keyVersion) = when (sigVersion) {
            SigVersion.SIGVERSION_TAPSCRIPT -> Pair(1, 0)
            else -> Pair(0, 0)
        }
        val spendType = 2 * extFlag + (if (annex != null) 1 else 0)
        out.write(spendType)
        val inputType = sighashType and SigHash.SIGHASH_INPUT_MASK
        if (inputType == SigHash.SIGHASH_ANYONECANPAY) {
            OutPoint.write(txIn[inputIndex].outPoint, out)
            TxOut.write(inputs[inputIndex], out)
            writeUInt32(txIn[inputIndex].sequence.toUInt(), out)
        } else {
            writeUInt32(inputIndex.toUInt(), out)
        }
        if (annex != null) {
            val buffer = ByteArrayOutput()
            writeScript(annex, buffer)
            val annexHash = Crypto.sha256(buffer.toByteArray())
            out.write(annexHash)
        }
        val outputType = if (sighashType == SigHash.SIGHASH_DEFAULT) SigHash.SIGHASH_ALL else sighashType and SigHash.SIGHASH_OUTPUT_MASK
        if (outputType == SigHash.SIGHASH_SINGLE) {
            require(inputIndex < txOut.size) { "SIGHASH_SINGLE requires a corresponding output" }
            out.write(Crypto.sha256(TxOut.write(txOut[inputIndex])))
        }
        if (sigVersion == SigVersion.SIGVERSION_TAPSCRIPT) {
            require(tapleaf != null) { "tapleaf hash is missing" }
            out.write(tapleaf)
            out.write(keyVersion)
            writeUInt32((codeSeparatorPos ?: 0xFFFFFFFFL).toUInt(), out)
        }
        val preimage = out.toByteArray()
        return Crypto.taggedHash(preimage, "TapSighash")
    }

    /**
     * @param inputIndex index of the transaction input being signed
     * @param inputs UTXOs spent by this transaction
     * @param sighashType signature hash type
     * @param sigVersion signature version
     * @param tapleaf when spending a tapscript, the hash of the corresponding script leaf must be provided
     * @param annex (optional) taproot annex
     */
    public fun Transaction.hashForSigningSchnorr(
        inputIndex: Int,
        inputs: List<TxOut>,
        sighashType: Int,
        sigVersion: Int,
        tapleaf: ByteVector32? = null,
        annex: ByteVector? = null,
        codeSeparatorPos: Long? = null,
    ): ByteVector32 = hashForSigningSchnorr(inputIndex, SpentOutputs(inputs), sighashType, sigVersion, tapleaf, annex, codeSeparatorPos)

    /** Use this function when spending a taproot key path. */
    public fun Transaction.hashForSigningTaprootKeyPath(inputIndex: Int, inputs: SpentOutputs, sighashType: Int, annex: ByteVector? = null): ByteVector32 {
        return hashForSigningSchnorr(inputIndex, inputs, sighashType, SigVersion.SIGVERSION_TAPROOT, annex = annex)
    }

    public fun Transaction.hashForSigningTaprootKeyPath(inputIndex: Int, inputs: List<TxOut>, sighashType: Int, annex: ByteVector? = null): ByteVector32 {
        return hashForSigningSchnorr(inputIndex, SpentOutputs(inputs), sighashType, SigVersion.SIGVERSION_TAPROOT, annex = annex)
    }

    /** Use this function when spending a taproot script path. */
    public fun Transaction.hashForSigningTaprootScriptPath(inputIndex: Int, inputs: SpentOutputs, sighashType: Int, tapleaf: ByteVector32, annex: ByteVector? = null): ByteVector32 {
        return hashForSigningSchnorr(inputIndex, inputs, sighashType, SigVersion.SIGVERSION_TAPSCRIPT, tapleaf, annex)
    }

    public fun Transaction.hashForSigningTaprootScriptPath(inputIndex: Int, inputs: List<TxOut>, sighashType: Int, tapleaf: ByteVector32, annex: ByteVector? = null): ByteVector32 {
        return hashForSigningSchnorr(inputIndex, SpentOutputs(inputs), sighashType, SigVersion.SIGVERSION_TAPSCRIPT, tapleaf, annex)
    }

    /**
     * Sign a taproot tx input, using the internal key path.
     *
     * @param privateKey private key.
     * @param inputIndex index of the tx input that is being signed.
     * @param inputs list of all UTXOs spent by this transaction.
     * @param sighashType signature hash type, which will be appended to the signature (if not default).
     * @param scriptTree tapscript tree of the signed input, if it has script paths.
     * @return the schnorr signature of this tx for this specific tx input.
     */
    public fun Transaction.signInputTaprootKeyPath(privateKey: PrivateKey, inputIndex: Int, inputs: SpentOutputs, sighashType: Int, scriptTree: ScriptTree?, annex: ByteVector? = null, auxrand32: ByteVector32? = null): ByteVector64 {
        val data = hashForSigningTaprootKeyPath(inputIndex, inputs, sighashType, annex)
        val tweak = scriptTree?.hash()?.let { TaprootTweak.ScriptPathTweak(it) } ?: TaprootTweak.KeyPathTweak
        return Crypto.signSchnorr(data, privateKey, tweak, auxrand32)
    }

    public fun Transaction.signInputTaprootKeyPath(privateKey: PrivateKey, inputIndex: Int, inputs: List<TxOut>, sighashType: Int, scriptTree: ScriptTree?, annex: ByteVector? = null, auxrand32: ByteVector32? = null): ByteVector64 =
        signInputTaprootKeyPath(privateKey, inputIndex, SpentOutputs(inputs), sighashType, scriptTree, annex, auxrand32)

    /**
     * Sign a taproot tx input, using one of its script paths.
     *
     * @param privateKey private key.
     * @param inputIndex index of the tx input that is being signed.
     * @param inputs list of all UTXOs spent by this transaction.
     * @param sighashType signature hash type, which will be appended to the signature (if not default).
     * @param tapleaf tapscript leaf hash of the script that is being spent.
     * @return the schnorr signature of this tx for this specific tx input and the given script leaf.
     */
    public fun Transaction.signInputTaprootScriptPath(
        privateKey: PrivateKey,
        inputIndex: Int,
        inputs: SpentOutputs,
        sighashType: Int,
        tapleaf: ByteVector32,
        annex: ByteVector? = null,
        auxrand32: ByteVector32? = null
    ): ByteVector64 {
        val data = hashForSigningTaprootScriptPath(inputIndex, inputs, sighashType, tapleaf, annex)
        return Crypto.signSchnorr(data, privateKey, null, auxrand32)
    }

    public fun Transaction.signInputTaprootScriptPath(
        privateKey: PrivateKey,
        inputIndex: Int,
        inputs: List<TxOut>,
        sighashType: Int,
        tapleaf: ByteVector32,
        annex: ByteVector? = null,
        auxrand32: ByteVector32? = null
    ): ByteVector64 = signInputTaprootScriptPath(privateKey, inputIndex, SpentOutputs(inputs), sighashType, tapleaf, annex, auxrand32)

    /**
     * Check all transaction witnesses for standardness
     * @param spentOutputs outputs spent by this transaction
     * @return true if all witnesses pass standardness checks
     */
    public fun Transaction.isWitnessStandard(spentOutputs: Map<OutPoint, TxOut>): Boolean {
        if (isCoinbase())
            return true // Coinbases are skipped

        val prevouts = SpentOutputs(txIn.map { spentOutputs[it.outPoint] ?: TxOut(Satoshi(-1L), ByteVector.empty) })
        for (i in txIn.indices) {
            // We don't care if witness for this input is empty, since it must not be bloated.
            // If the script is invalid without witness, it would be caught sooner or later during validation.
            if (txIn[i].witness.isNull())
                continue

            val prev = spentOutputs[txIn[i].outPoint] ?: TxOut(Satoshi(-1L), ByteVector.empty)

            // get the scriptPubKey corresponding to this input:
            var prevScript = prev.publicKeyScript

            // witness stuffing detected
            if (Script.isPay2Anchor(prevScript)) {
                return false
            }

            var p2sh = false
            if (Script.isPay2sh(prevScript.toByteArray())) {
                // If the scriptPubKey is P2SH, we try to extract the redeemScript casually by converting the scriptSig
                // into a stack. We do not check IsPushOnly nor compare the hash as these will be done later anyway.
                // If the check fails at this stage, we know that this txid must be a bad one.
                // We use SCRIPT_VERIFY_NONE so the lazy hashes in prevouts will never be computed
                val ctx = ScriptTest.Context(this, i, prev.amount, prevouts)
                val runner = ScriptTest.Runner(ctx, ScriptFlags.SCRIPT_VERIFY_NONE)
                val stack = runCatching { runner.run(txIn[i].signatureScript.toByteArray(), SigVersion.SIGVERSION_BASE) }.getOrElse { return false }
                if (stack.isEmpty())
                    return false
                // our stack is top-first: the redeem script (last element pushed) is at the head
                prevScript = stack.first()
                p2sh = true
            }

            // Non-witness program must not be associated with any witness
            val (witnessVersion, witnessProgram) = Script.isWitnessProgram(prevScript.toByteArray()) ?: return false

            // Check P2WSH standard limits
            if (witnessVersion == 0 && witnessProgram.size == Script.WITNESS_V0_SCRIPTHASH_SIZE) {
                if (txIn[i].witness.stack.last().size() > Script.MAX_STANDARD_P2WSH_SCRIPT_SIZE)
                    return false
                val sizeWitnessStack = txIn[i].witness.stack.size - 1
                if (sizeWitnessStack > Script.MAX_STANDARD_P2WSH_STACK_ITEMS)
                    return false
                for (j in 0 until sizeWitnessStack) {
                    if (txIn[i].witness.stack[j].size() > Script.MAX_STANDARD_P2WSH_STACK_ITEM_SIZE)
                        return false
                }
            }

            // Check policy limits for Taproot spends:
            // - MAX_STANDARD_TAPSCRIPT_STACK_ITEM_SIZE limit for stack item size
            // - No annexes
            if (witnessVersion == 1 && witnessProgram.size == Script.WITNESS_V1_TAPROOT_SIZE && !p2sh) {
                // Taproot spend (non-P2SH-wrapped, version 1, witness program size 32; see BIP 341)
                var stack = txIn[i].witness.stack
                if (stack.size >= 2 && !stack.last().isEmpty() && stack.last()[0].toInt() == Script.ANNEX_TAG) {
                    // Annexes are nonstandard as long as no semantics are defined for them.
                    return false
                }
                if (stack.size >= 2) {
                    // Script path spend (2 or more stack elements after removing optional annex)
                    val control_block = stack.last()
                    stack = stack.dropLast(2)
                    if (control_block.isEmpty()) return false // Empty control block is invalid
                    if ((control_block[0].toInt() and Script.TAPROOT_LEAF_MASK) == Script.TAPROOT_LEAF_TAPSCRIPT) {
                        // Leaf version 0xc0 (aka Tapscript, see BIP 342)
                        if (stack.any { it.size() > Script.MAX_STANDARD_TAPSCRIPT_STACK_ITEM_SIZE })
                            return false
                    }
                } else if (stack.size == 1) {
                    // Key path spend (1 stack element after removing optional annex)
                    // (no policy rules apply)
                } else {
                    // 0 stack elements; this is already invalid by consensus rules
                    return false
                }
            }
        }
        return true
    }

    public fun Transaction.correctlySpends(previousOutputs: Map<OutPoint, TxOut>, scriptFlags: Int) {
        val prevouts = SpentOutputs(txIn.map { previousOutputs[it.outPoint]!! })
        for (i in 0 until txIn.count()) {
            if (OutPoint.isCoinbase(txIn.elementAt(i).outPoint)) continue
            val prevOutput = previousOutputs.getValue(txIn[i].outPoint)
            val prevOutputScript = prevOutput.publicKeyScript
            val amount = prevOutput.amount
            val ctx = ScriptTest.Context(this, i, amount, prevouts)
            val runner = ScriptTest.Runner(ctx, scriptFlags)
            if (!runner.verifyScripts(txIn[i].signatureScript, prevOutputScript, txIn[i].witness)) throw RuntimeException("tx ${txid} does not spend its input #$i")
        }
    }

    public fun Transaction.correctlySpends(inputs: List<Transaction>, scriptFlags: Int) {
        val map = mutableMapOf<OutPoint, TxOut>()
        for (outPoint in txIn.map { it.outPoint }) {
            val prevTx = inputs.find { it.txid == outPoint.txid }
            val prevOut = prevTx?.txOut!![outPoint.index.toInt()]
            map[outPoint] = prevOut
        }
        correctlySpends(map.toMap(), scriptFlags)
    }

    public fun Transaction.correctlySpends(input: Transaction, scriptFlags: Int) {
        correctlySpends(listOf(input), scriptFlags)
    }

        internal fun amountsSha256(inputs: List<TxOut>): ByteArray {
            val buffer = ByteArrayOutput()
            inputs.forEach { writeUInt64(it.amount.toULong(), buffer) }
            return Crypto.sha256(buffer.toByteArray())
        }


        internal fun scriptPubkeysSha256(inputs: List<TxOut>): ByteArray {
            val buffer = ByteArrayOutput()
            inputs.forEach { writeScript(it.publicKeyScript, buffer) }
            return Crypto.sha256(buffer.toByteArray())
        }


public fun Transaction.signInputLegacy(inputIndex: Int, previousOutputScript: ByteArray, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteArray {
    if (signatureVersion != SigVersion.SIGVERSION_BASE) return signInput(inputIndex, previousOutputScript, sighashType, amount, signatureVersion, privateKey)
    val sig = Crypto.sign(hashForSigning(inputIndex, previousOutputScript, sighashType), privateKey)
    return Transaction.encodeWitnessEcdsaSig(sig, sighashType)
}

public fun Transaction.signInputLegacy(inputIndex: Int, previousOutputScript: ByteVector, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteArray =
    signInputLegacy(inputIndex, previousOutputScript.toByteArray(), sighashType, amount, signatureVersion, privateKey)

public fun Transaction.signInputLegacy(inputIndex: Int, previousOutputScript: List<ScriptElt>, sighashType: Int, amount: Satoshi, signatureVersion: Int, privateKey: PrivateKey): ByteArray =
    signInputLegacy(inputIndex, Script.write(previousOutputScript), sighashType, amount, signatureVersion, privateKey)

public fun Transaction.signInputLegacy(inputIndex: Int, previousOutputScript: ByteArray, sighashType: Int, privateKey: PrivateKey): ByteArray =
    signInputLegacy(inputIndex, previousOutputScript, sighashType, Satoshi(0L), SigVersion.SIGVERSION_BASE, privateKey)

public fun Transaction.signInputLegacy(inputIndex: Int, previousOutputScript: ByteVector, sighashType: Int, privateKey: PrivateKey): ByteArray =
    signInputLegacy(inputIndex, previousOutputScript.toByteArray(), sighashType, privateKey)

public fun Transaction.signInputLegacy(inputIndex: Int, previousOutputScript: List<ScriptElt>, sighashType: Int, privateKey: PrivateKey): ByteArray =
    signInputLegacy(inputIndex, Script.write(previousOutputScript), sighashType, privateKey)
