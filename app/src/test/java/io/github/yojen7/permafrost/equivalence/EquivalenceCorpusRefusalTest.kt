package io.github.yojen7.permafrost.equivalence

import io.github.yojen7.permafrost.signer.Signed
import io.github.yojen7.permafrost.bitcoin.singleSigScope
import io.github.yojen7.permafrost.bitcoin.walletKey
import io.github.yojen7.permafrost.bitcoin.Kat06
import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.OP_RETURN
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.ScriptWitness
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.XonlyPublicKey
import io.github.yojen7.permafrost.btc.psbt.DataEntry
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.SignPsbtResult
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.domain.bitcoin.carried.SignPolicy
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.assertMatchesGolden
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.escape
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.katMaster
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.katSeed
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.mainnetTwoInputPsbt
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.readPsbt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 0 (R-001) refusal equivalence corpus: exact category, message, input/output indices,
 * multi-item grouping and strict stage ordering across SigningGate, SignPolicy and PsbtSigner.
 */
class EquivalenceCorpusRefusalTest {

    private fun describeInputRefusal(r: InputSigningRefusal): String = when (r) {
        is InputSigningRefusal.NotThisWallet -> "IN:NotThisWallet(${r.inputIndex})"
        is InputSigningRefusal.SeveralKeys -> "IN:SeveralKeys(${r.inputIndex})"
        is InputSigningRefusal.KeyMismatch -> "IN:KeyMismatch(${r.inputIndex},${r.keyPath})"
        is InputSigningRefusal.OutsideWallet -> "IN:OutsideWallet(${r.inputIndex},${r.keyPath},${r.accountPath})"
        is InputSigningRefusal.AlreadyFinalized -> "IN:AlreadyFinalized(${r.inputIndex})"
        is InputSigningRefusal.TaprootFields -> "IN:TaprootFields(${r.inputIndex})"
        is InputSigningRefusal.MissingPreviousTransaction -> "IN:MissingPreviousTransaction(${r.inputIndex})"
        is InputSigningRefusal.SighashNotAllowed -> "IN:SighashNotAllowed(${r.inputIndex},0x${r.sighashType.toUInt().toString(16)})"
        is InputSigningRefusal.SignatureNotVerified -> "IN:SignatureNotVerified(${r.inputIndex})"
        is InputSigningRefusal.Other -> "IN:Other(${r.inputIndex},${escape(r.reason)})"
    }

    private fun describeOutputRefusal(r: OutputSigningRefusal): String = when (r) {
        is OutputSigningRefusal.ClaimMismatch -> "OUT:ClaimMismatch(${r.outputIndex})"
        is OutputSigningRefusal.UntrackedIndex -> "OUT:UntrackedIndex(${r.outputIndex},${r.isChange},${r.index})"
        is OutputSigningRefusal.TaprootWrongLength -> "OUT:TaprootWrongLength(${r.outputIndex},${r.programSize})"
        is OutputSigningRefusal.FutureSegwitVersion -> "OUT:FutureSegwitVersion(${r.outputIndex},${r.version})"
        is OutputSigningRefusal.SegwitWrongLength -> "OUT:SegwitWrongLength(${r.outputIndex},${r.programSize})"
        is OutputSigningRefusal.AddressLookalike -> "OUT:AddressLookalike(${r.outputIndex})"
        is OutputSigningRefusal.DataOutput -> "OUT:DataOutput(${r.outputIndex})"
        is OutputSigningRefusal.NoAddress -> "OUT:NoAddress(${r.outputIndex})"
    }

    private fun formatRefusal(caseId: String, stage: String, refusal: SigningRefusal): String {
        val categories = when {
            refusal.inputs.isNotEmpty() -> refusal.inputs.joinToString(";") { describeInputRefusal(it) }
            refusal.outputs.isNotEmpty() -> refusal.outputs.joinToString(";") { describeOutputRefusal(it) }
            else -> "TX_LEVEL"
        }
        return listOf("REFUSAL", caseId, stage, categories, escape(refusal.message)).joinToString("\t")
    }

    private fun recordGateAndSigner(
        rows: MutableList<String>,
        caseId: String,
        stage: String,
        psbt: Psbt,
        master: DeterministicWallet.ExtendedPrivateKey = Kat06.master,
        isTestnet: Boolean = true,
        accountPath: String = "m/84'/1'/0'",
    ) {
        val scope = singleSigScope(accountPath)
        val gate = SigningGate.check(psbt, walletKey(master, isTestnet), scope)
        assertTrue("$caseId: gate must refuse, got $gate", gate is Either.Left)
        val signed = PsbtSigner.signParsedPsbt(psbt, walletKey(master, isTestnet), scope)
        assertTrue("$caseId: signer must refuse, got $signed", signed is Either.Left)
        val gateRefusal = (gate as Either.Left).value
        val signRefusal = (signed as Either.Left).value
        assertEquals("$caseId: gate and signer refusals must match", gateRefusal, signRefusal)
        rows += formatRefusal(caseId, stage, gateRefusal)
    }

    private fun kat06Base(): Psbt = readPsbt(KatKit.case("kat-06").unsignedPsbt)
    private fun kat06In(): Input.WitnessInput.PartiallySignedWitnessInput =
        kat06Base().inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput

    private fun kat06WithOutputBytes(index: Int, scriptHex: String, claims: Map<io.github.yojen7.permafrost.btc.PublicKey, KeyPathWithMaster> = emptyMap()): Psbt {
        val base = kat06Base()
        val tx = base.global.tx
        val outs = tx.txOut.toMutableList()
        outs[index] = TxOut(outs[index].amount, ByteVector(scriptHex))
        val psbtOuts = base.outputs.toMutableList()
        psbtOuts[index] = Output.WitnessOutput(null, null, claims, null, emptyMap(), emptyList())
        return Psbt(base.global.copy(tx = tx.copy(txOut = outs)), base.inputs, psbtOuts)
    }

    internal fun computeRows(): List<String> {
        val rows = ArrayList<String>()
        val k1Master = katMaster(KatKit.wallet("K1"))
        val k3Master = katMaster(KatKit.wallet("K3"))
        try {
            // ---- Stage 1: Silent payment fields ----
            val spGlobal = kat06Base().let { b ->
                b.copy(global = b.global.copy(unknown = listOf(DataEntry(ByteVector("07" + "02".repeat(33)), ByteVector(ByteArray(33) { 1 })))))
            }
            recordGateAndSigner(rows, "stage1-sp-global-ecdh", "S1", spGlobal)

            val spInput = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(unknown = listOf(DataEntry(ByteVector("20"), ByteVector(ByteArray(32) { 2 }))))))
            }
            recordGateAndSigner(rows, "stage1-sp-input-tweak", "S1", spInput)

            val spOutput = kat06Base().let { b ->
                val out0 = b.outputs[0] as Output.UnspecifiedOutput
                b.copy(outputs = listOf(out0.copy(unknown = listOf(DataEntry(ByteVector("09"), ByteVector(ByteArray(66) { 3 })))), b.outputs[1]))
            }
            recordGateAndSigner(rows, "stage1-sp-output-info", "S1", spOutput)

            val spNonMinimal = kat06Base().let { b ->
                b.copy(global = b.global.copy(unknown = listOf(DataEntry(ByteVector("fd0700"), ByteVector("01")))))
            }
            recordGateAndSigner(rows, "stage1-sp-nonminimal-type", "S1", spNonMinimal)

            // ---- Stage 2: Message-signing shape ----
            val msgV0 = kat06Base().let { b -> b.copy(global = b.global.copy(tx = b.global.tx.copy(version = 0))) }
            recordGateAndSigner(rows, "stage2-msg-version-0", "S2", msgV0)

            val msgZeroOpReturn = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                val zeroUtxo = inp.txOut.copy(amount = Satoshi(0))
                val tx = b.global.tx.copy(txOut = listOf(TxOut(Satoshi(0), Script.write(listOf(OP_RETURN)))))
                Psbt(b.global.copy(tx = tx), listOf(inp.copy(txOut = zeroUtxo, nonWitnessUtxo = null)), listOf(Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList())))
            }
            recordGateAndSigner(rows, "stage2-msg-zero-opreturn", "S2", msgZeroOpReturn)

            // ---- Stage 3: Unsupported input ----
            val noUtxo = kat06Base().let { b ->
                b.copy(inputs = listOf(Input.PartiallySignedInputWithoutUtxo(null, kat06In().derivationPaths, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList())))
            }
            recordGateAndSigner(rows, "stage3-unsupported-missing-utxo", "S3", noUtxo)

            val legacyIn = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(Input.NonWitnessInput.PartiallySignedNonWitnessInput(inp.nonWitnessUtxo!!, 1, null, emptyMap(), inp.derivationPaths, null, emptySet(), emptySet(), emptySet(), emptySet(), emptyList())))
            }
            recordGateAndSigner(rows, "stage3-unsupported-nonwitness", "S3", legacyIn)

            val p2wshIn = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(txOut = inp.txOut.copy(publicKeyScript = ByteVector("0020" + "11".repeat(32))), nonWitnessUtxo = null)))
            }
            recordGateAndSigner(rows, "stage3-unsupported-p2wsh", "S3", p2wshIn)

            val p2trIn = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(txOut = inp.txOut.copy(publicKeyScript = ByteVector("5120" + "22".repeat(32))), nonWitnessUtxo = null)))
            }
            recordGateAndSigner(rows, "stage3-unsupported-p2tr", "S3", p2trIn)

            // ---- Stage 4: Wrong network ----
            recordGateAndSigner(rows, "stage4-mainnet-wallet-testnet-psbt", "S4", kat06Base(), k1Master, isTestnet = false, accountPath = "m/84'/0'/0'")
            recordGateAndSigner(rows, "stage4-testnet-wallet-mainnet-psbt", "S4", mainnetTwoInputPsbt(), k1Master, isTestnet = true, accountPath = "m/84'/1'/0'")

            // ---- Stage 5: Per-input refusals ----
            val finalizedIn = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(Input.WitnessInput.FinalizedWitnessInput(inp.txOut, inp.nonWitnessUtxo, ScriptWitness.empty, null, emptySet(), emptySet(), emptySet(), emptySet(), emptyList())))
            }
            recordGateAndSigner(rows, "stage5-already-finalized", "S5", finalizedIn)

            val taprootKeyIn = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(taprootInternalKey = XonlyPublicKey(Kat06.key(0, 0)))))
            }
            recordGateAndSigner(rows, "stage5-taproot-internal-key", "S5", taprootKeyIn)

            val taprootUnknownLeaf = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(unknown = listOf(DataEntry(ByteVector("15" + "33".repeat(33)), ByteVector("51c0"))))))
            }
            recordGateAndSigner(rows, "stage5-taproot-unknown-leaf", "S5", taprootUnknownLeaf)

            recordGateAndSigner(rows, "stage5-not-this-wallet", "S5", readPsbt(KatKit.case("kat-01").unsignedPsbt), k1Master, isTestnet = true, accountPath = "m/84'/1'/0'")

            val severalKeys = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                val second = Kat06.key(0, 1) to KeyPathWithMaster(Kat06.fingerprint, Kat06.accountPath.append(listOf(0L, 1L)))
                b.copy(inputs = listOf(inp.copy(derivationPaths = inp.derivationPaths + second)))
            }
            recordGateAndSigner(rows, "stage5-several-keys", "S5", severalKeys)

            val outsideAccount = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                val otherPath = KeyPath("m/84'/1'/1'/0/0")
                val otherKey = Kat06.master.derivePrivateKey(otherPath).publicKey
                b.copy(inputs = listOf(inp.copy(derivationPaths = mapOf(otherKey to KeyPathWithMaster(Kat06.fingerprint, otherPath)))))
            }
            recordGateAndSigner(rows, "stage5-outside-wallet-account1", "S5", outsideAccount)

            val outsideMaster = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(derivationPaths = mapOf(Kat06.master.publicKey to KeyPathWithMaster(Kat06.fingerprint, KeyPath.empty)))))
            }
            recordGateAndSigner(rows, "stage5-outside-wallet-master", "S5", outsideMaster)

            val keyMismatch = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(derivationPaths = mapOf(Kat06.key(0, 1) to KeyPathWithMaster(Kat06.fingerprint, Kat06.accountPath.append(listOf(0L, 1L)))))))
            }
            recordGateAndSigner(rows, "stage5-key-mismatch", "S5", keyMismatch)

            for ((label, sh) in listOf(
                "0x00" to 0x00,
                "0x02" to SigHash.SIGHASH_NONE,
                "0x03" to SigHash.SIGHASH_SINGLE,
                "0x81" to (SigHash.SIGHASH_ALL or SigHash.SIGHASH_ANYONECANPAY),
                "0x101" to 0x101,
                "0xffffffff" to -1,
            )) {
                val shPsbt = kat06Base().let { b ->
                    val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                    b.copy(inputs = listOf(inp.copy(sighashType = sh)))
                }
                recordGateAndSigner(rows, "stage5-sighash-$label", "S5", shPsbt)
            }

            // Multi-input mixed refusal order
            val multiMixed = mainnetTwoInputPsbt().let { b ->
                val in0 = (b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput).copy(derivationPaths = emptyMap())
                val in1 = (b.inputs[1] as Input.WitnessInput.PartiallySignedWitnessInput).copy(sighashType = SigHash.SIGHASH_NONE)
                b.copy(inputs = listOf(in0, in1))
            }
            recordGateAndSigner(rows, "stage5-multi-mixed-in0-notwallet-in1-sighash", "S5", multiMixed, k1Master, isTestnet = false, accountPath = "m/84'/0'/0'")

            // ---- Stage 6: Per-output refusals ----
            recordGateAndSigner(rows, "stage6-out-taproot-wrong-len-20", "S6", kat06WithOutputBytes(0, "5114" + "aa".repeat(20)))
            recordGateAndSigner(rows, "stage6-out-future-segwit-v2", "S6", kat06WithOutputBytes(0, "5214" + "bb".repeat(20)))
            recordGateAndSigner(rows, "stage6-out-segwit-v0-wrong-len-16", "S6", kat06WithOutputBytes(0, "0010" + "cc".repeat(16)))
            recordGateAndSigner(rows, "stage6-out-lookalike-nonminimal-p2wpkh", "S6", kat06WithOutputBytes(0, "004c14" + "dd".repeat(20)))
            recordGateAndSigner(rows, "stage6-out-data-opreturn", "S6", kat06WithOutputBytes(0, "6a04deadbeef"))
            recordGateAndSigner(rows, "stage6-out-bare-optrue", "S6", kat06WithOutputBytes(0, "51"))
            recordGateAndSigner(rows, "stage6-out-claim-mismatch", "S6", Kat06.falseChangeClaim())
            recordGateAndSigner(rows, "stage6-out-untracked-change-2000", "S6", Kat06.changeAt(1, 2000, declared = true))
            recordGateAndSigner(rows, "stage6-out-untracked-receive-2000", "S6", Kat06.changeAt(0, 2000, declared = true))

            // Multi-output mixed + grouped ordering
            val multiOutMixed = kat06WithOutputBytes(0, "6a021234").let { b ->
                val tx = b.global.tx
                val outs = tx.txOut.toMutableList()
                outs[1] = TxOut(outs[1].amount, ByteVector("5114" + "ee".repeat(20)))
                b.copy(global = b.global.copy(tx = tx.copy(txOut = outs)))
            }
            recordGateAndSigner(rows, "stage6-multi-out-data-then-taprootlen", "S6", multiOutMixed)

            val multiOutClaimBoth = run {
                val claim = Kat06.claim(Kat06.key(1, 0), 1, 0)
                val another = DeterministicWallet.generate(ByteArray(32) { 9 }).publicKey
                Kat06.withOutput(1, Script.pay2wpkh(another), claim, base = Kat06.withOutput(0, Script.pay2wpkh(Kat06.stranger), claim))
            }
            recordGateAndSigner(rows, "stage6-multi-out-both-claim-mismatch", "S6", multiOutClaimBoth)

            // ---- Stage 7: Transaction validity ----
            val noOutputs = kat06Base().let { b ->
                Psbt(b.global.copy(tx = b.global.tx.copy(txOut = emptyList())), b.inputs, emptyList())
            }
            recordGateAndSigner(rows, "stage7-tx-no-outputs", "S7", noOutputs)

            val outputsExceedInputs = kat06Base().let { b ->
                val tx = b.global.tx
                val outs = tx.txOut.toMutableList()
                outs[0] = outs[0].copy(amount = Satoshi(120_141))
                b.copy(global = b.global.copy(tx = tx.copy(txOut = outs)))
            }
            recordGateAndSigner(rows, "stage7-tx-outputs-exceed-inputs", "S7", outputsExceedInputs)

            val outputsOverflow = kat06Base().let { b ->
                val tx = b.global.tx
                val maxSat = Satoshi.MAX_MONEY
                val txOuts = listOf(TxOut(maxSat, tx.txOut[0].publicKeyScript), TxOut(Satoshi(1), tx.txOut[0].publicKeyScript))
                Psbt(b.global.copy(tx = tx.copy(txOut = txOuts)), b.inputs, List(2) { Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()) })
            }
            recordGateAndSigner(rows, "stage7-tx-outputs-over-21m", "S7", outputsOverflow)

            val inputsOverflow = mainnetTwoInputPsbt().let { b ->
                val maxTxOut0 = (b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput).txOut.copy(amount = Satoshi.MAX_MONEY)
                val maxTxOut1 = (b.inputs[1] as Input.WitnessInput.PartiallySignedWitnessInput).txOut.copy(amount = Satoshi(1))
                val prev0 = (b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput).nonWitnessUtxo!!.copy(txOut = listOf(maxTxOut0))
                val prev1 = (b.inputs[1] as Input.WitnessInput.PartiallySignedWitnessInput).nonWitnessUtxo!!.copy(txOut = listOf(maxTxOut1))
                val tx = b.global.tx.copy(txIn = listOf(TxIn(OutPoint(prev0, 0L), ByteVector.empty, 0xfffffffdL), TxIn(OutPoint(prev1, 0L), ByteVector.empty, 0xfffffffdL)))
                val i0 = (b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput).copy(txOut = maxTxOut0, nonWitnessUtxo = prev0)
                val i1 = (b.inputs[1] as Input.WitnessInput.PartiallySignedWitnessInput).copy(txOut = maxTxOut1, nonWitnessUtxo = prev1)
                b.copy(global = b.global.copy(tx = tx), inputs = listOf(i0, i1))
            }
            recordGateAndSigner(rows, "stage7-tx-inputs-over-21m", "S7", inputsOverflow, k1Master, isTestnet = false, accountPath = "m/84'/0'/0'")

            // ---- Stage 8: Fee verification ----
            for (katId in listOf("kat-03", "kat-04", "kat-05")) {
                recordGateAndSigner(rows, "stage8-$katId-missing-prevtx", "S8", readPsbt(KatKit.case(katId).unsignedPsbt), k3Master, isTestnet = true, accountPath = "m/84'/1'/0'")
            }

            val missingOnePrevTx = mainnetTwoInputPsbt().let { b ->
                val i1 = (b.inputs[1] as Input.WitnessInput.PartiallySignedWitnessInput).copy(nonWitnessUtxo = null)
                b.copy(inputs = listOf(b.inputs[0], i1))
            }
            recordGateAndSigner(rows, "stage8-two-inputs-missing-only-in1", "S8", missingOnePrevTx, k1Master, isTestnet = false, accountPath = "m/84'/0'/0'")

            // ---- Post-gate: PsbtSigner & SignPolicy ----
            // The row's name is from when the signer took base64 text: bytes that hold no PSBT
            val unreadable = PsbtSigner.signPsbt("not-valid-base64!!!".toByteArray(), walletKey(k1Master, true), Kat06.scope)
            rows += formatRefusal("post-unreadable-base64", "POST", (unreadable as Signed.Refused).refusal)

            val faultyVerify = PsbtSigner.signParsedPsbt(
                kat06Base(), walletKey(k1Master, true), Kat06.scope,
                signInput = { u, k, idx ->
                    u.sign(k, idx).map { res ->
                        val inp = res.psbt.inputs[idx] as Input.WitnessInput.PartiallySignedWitnessInput
                        val pk = k.publicKey()
                        val bad = inp.partialSigs.getValue(pk).toByteArray().also { it[it.size - 2] = (it[it.size - 2].toInt() xor 1).toByte() }
                        val bv = ByteVector(bad)
                        val updated = inp.copy(partialSigs = inp.partialSigs + (pk to bv))
                        SignPsbtResult(res.psbt.copy(inputs = listOf(updated)), bv)
                    }
                },
            )
            rows += formatRefusal("post-signature-not-verified", "POST", (faultyVerify as Either.Left).value)

            val wipedDuringSign = run {
                val seed = katSeed(KatKit.wallet("K1"))
                val keys = BitcoinService().walletFromSeed(seed, "m/84'/1'/0'")!!
                seed.fill(0)
                val state = WalletState("w", "m/84'/1'/0'", keys.fingerprint, keys.master, keys.accountPublicKey)
                val res = PsbtSigner.signParsedPsbt(
                    kat06Base(), state.key(), Kat06.scope,
                    signInput = { u, k, idx -> u.sign(k, idx).also { state.wipe() } },
                )
                (res as Either.Left).value
            }
            rows += formatRefusal("post-release-refusal-wiped", "POST", wipedDuringSign)

            val policyPrevMismatch = run {
                val base = kat06Base()
                val inp = base.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                val lied = base.copy(inputs = listOf(inp.copy(txOut = inp.txOut.copy(amount = Satoshi(999_999)))))
                val k = k1Master.derivePrivateKey(KeyPath("m/84'/1'/0'/0/0")).privateKey
                try {
                    SigningRefusal.of(listOf(SignPolicy.refusal(lied, k, 0, trustWitnessUtxo = false)!!))
                } finally {
                    k.wipe()
                }
            }
            rows += formatRefusal("policy-prevtx-mismatch", "POLICY", policyPrevMismatch)

            // ---- Strict Stage Precedence / Ordering Matrix ----
            // S1 (SP field) beats S2 (version 0)
            val s1BeatsS2 = spGlobal.let { b -> b.copy(global = b.global.copy(tx = b.global.tx.copy(version = 0))) }
            recordGateAndSigner(rows, "order-s1-beats-s2", "ORD", s1BeatsS2)

            // S2 (version 0) beats S3 (missing UTXO)
            val s2BeatsS3 = noUtxo.let { b -> b.copy(global = b.global.copy(tx = b.global.tx.copy(version = 0))) }
            recordGateAndSigner(rows, "order-s2-beats-s3", "ORD", s2BeatsS3)

            // S3 (missing UTXO) beats S4 (wrong network)
            recordGateAndSigner(rows, "order-s3-beats-s4", "ORD", noUtxo, k1Master, isTestnet = false, accountPath = "m/84'/0'/0'")

            // S4 (wrong network) beats S5 (sighash not allowed)
            val wrongNetAndSighash = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(sighashType = SigHash.SIGHASH_NONE)))
            }
            recordGateAndSigner(rows, "order-s4-beats-s5", "ORD", wrongNetAndSighash, k1Master, isTestnet = false, accountPath = "m/84'/0'/0'")

            // S5 (input sighash) beats S6 (output OP_RETURN)
            val s5BeatsS6 = kat06WithOutputBytes(0, "6a04deadbeef").let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(sighashType = SigHash.SIGHASH_NONE)))
            }
            recordGateAndSigner(rows, "order-s5-beats-s6", "ORD", s5BeatsS6)

            // Intra-S5: TaprootFields beats NotThisWallet
            val taprootBeatsNotWallet = kat06Base().let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(derivationPaths = emptyMap(), taprootInternalKey = XonlyPublicKey(Kat06.key(0, 0)))))
            }
            recordGateAndSigner(rows, "order-s5-taproot-beats-notwallet", "ORD", taprootBeatsNotWallet)

            // Intra-S5: OutsideWallet beats SighashNotAllowed
            val outsideBeatsSighash = outsideAccount.let { b ->
                val inp = b.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                b.copy(inputs = listOf(inp.copy(sighashType = SigHash.SIGHASH_NONE)))
            }
            recordGateAndSigner(rows, "order-s5-outside-beats-sighash", "ORD", outsideBeatsSighash)

            // S6 (output OP_RETURN) beats S7 (outputs > inputs)
            val s6BeatsS7 = kat06WithOutputBytes(0, "6a04deadbeef").let { b ->
                val tx = b.global.tx
                val outs = tx.txOut.toMutableList()
                outs[0] = outs[0].copy(amount = Satoshi(200_000))
                b.copy(global = b.global.copy(tx = tx.copy(txOut = outs)))
            }
            recordGateAndSigner(rows, "order-s6-beats-s7", "ORD", s6BeatsS7)

            // Intra-S6: OutputAddressRule (DataOutput) beats ClaimMismatch
            val dataBeatsClaimMismatch = kat06WithOutputBytes(1, "6a04deadbeef", Kat06.claim(Kat06.key(1, 0), 1, 0))
            recordGateAndSigner(rows, "order-s6-data-beats-claimmismatch", "ORD", dataBeatsClaimMismatch)

            // S7 (outputs > inputs) beats S8 (missing prevTx)
            val s7BeatsS8 = missingOnePrevTx.let { b ->
                val tx = b.global.tx
                val outs = tx.txOut.toMutableList()
                outs[0] = outs[0].copy(amount = Satoshi(200_000))
                b.copy(global = b.global.copy(tx = tx.copy(txOut = outs)))
            }
            recordGateAndSigner(rows, "order-s7-beats-s8", "ORD", s7BeatsS8, k1Master, isTestnet = false, accountPath = "m/84'/0'/0'")
        } finally {
            k1Master.wipe()
            k3Master.wipe()
        }
        return rows
    }

    @Test
    fun allRefusalCategoriesMessagesIndicesAndOrderMatchStage0Corpus() {
        assertMatchesGolden("refusals-corpus.tsv", computeRows())
    }
}
