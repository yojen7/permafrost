// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0

// Modified for Permafrost: the PSBT creator role, which only tests use, taken out of Psbt; see ABSORBED.md

package io.github.yojen7.permafrost.btc.psbt

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ScriptWitness
import io.github.yojen7.permafrost.btc.Transaction

/** The PSBT creator role (BIP-174): an unsigned PSBT for [tx], with no input or output data yet. */
fun Psbt(tx: Transaction): Psbt = Psbt(
    Global(Psbt.Version, tx.copy(txIn = tx.txIn.map { it.copy(signatureScript = ByteVector.empty, witness = ScriptWitness.empty) }), listOf(), listOf()),
    tx.txIn.map { Input.PartiallySignedInputWithoutUtxo(null, mapOf(), setOf(), setOf(), setOf(), setOf(), null, mapOf(), null, listOf()) },
    tx.txOut.map { Output.UnspecifiedOutput(mapOf(), null, mapOf(), listOf()) }
)
