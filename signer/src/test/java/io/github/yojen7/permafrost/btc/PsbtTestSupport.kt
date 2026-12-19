// Copyright 2021 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0

// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md
package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import io.github.yojen7.permafrost.btc.utils.Either

internal fun Psbt.updateWitnessInputTx(
    inputTx: Transaction,
    outputIndex: Int,
    redeemScript: List<ScriptElt>? = null,
    witnessScript: List<ScriptElt>? = null,
    sighashType: Int? = null,
    taprootInternalKey: XonlyPublicKey? = null,
): Either<UpdateFailure, Psbt> {
    val outPoint = OutPoint(inputTx, outputIndex.toLong())
    val inputIndex = global.tx.txIn.indexOfFirst { it.outPoint == outPoint }
    val previous = inputs[inputIndex]
    val input = Input.WitnessInput.PartiallySignedWitnessInput(
        inputTx.txOut[outputIndex], inputTx, sighashType, previous.partialSigs, previous.derivationPaths,
        redeemScript, witnessScript, previous.ripemd160, previous.sha256, previous.hash160, previous.hash256,
        previous.taprootKeySignature, previous.taprootDerivationPaths, taprootInternalKey, previous.unknown,
    )
    return Either.Right(copy(inputs = inputs.updated(inputIndex, input)))
}

internal fun Psbt.updateWitnessInput(
    outPoint: OutPoint,
    txOut: TxOut,
    redeemScript: List<ScriptElt>? = null,
    witnessScript: List<ScriptElt>? = null,
    sighashType: Int? = null,
): Either<UpdateFailure, Psbt> {
    val inputIndex = global.tx.txIn.indexOfFirst { it.outPoint == outPoint }
    val previous = inputs[inputIndex]
    val input = Input.WitnessInput.PartiallySignedWitnessInput(
        txOut, null, sighashType, previous.partialSigs, previous.derivationPaths,
        redeemScript, witnessScript, previous.ripemd160, previous.sha256, previous.hash160, previous.hash256,
        previous.taprootKeySignature, previous.taprootDerivationPaths, previous.taprootInternalKey, previous.unknown,
    )
    return Either.Right(copy(inputs = inputs.updated(inputIndex, input)))
}
