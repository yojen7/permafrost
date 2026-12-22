package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.internal.PsbtAnalyzer
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.btc.Bitcoin
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.XonlyPublicKey
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.btc.createMultiSigMofN
import io.github.yojen7.permafrost.btc.pay2sh
import io.github.yojen7.permafrost.btc.pay2wsh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every output of a transaction Permafrost signs is one of five address types: P2PKH, P2SH,
 * P2WPKH, P2WSH, and P2TR with exactly a 32-byte program (`OutputAddressRule`). A transaction with
 * any other output is refused whole, at review (the signing gate, as `Wallet.signingRefusal` asks
 * it) and again at signing (`PsbtSigner`, which then signs nothing), with the same reason, and the
 * review never shows such an output as an address.
 *
 * The case that prompted the rule: 23.2 BTC sent to five version 1 witness programs of 20 bytes,
 * which read as `bc1p…` addresses and which anyone can spend. A miner took the coins.
 *
 * Each PSBT spends one coin of the test mnemonic's wallet (100,000 sat at receive address 0, with
 * its previous transaction), on mainnet (m/84'/0'/0') or testnet (m/84'/1'/0'), so nothing but its
 * outputs can refuse it. Public test data only: never use these keys for real funds.
 */
class OutputAddressRuleTest {

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
            ""
        )
    )
    private val fingerprint = master.fingerprint()

    /** Someone else's key: not of this seed. */
    private val stranger: PublicKey = DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey

    /** The test mnemonic's wallet on one network. */
    private inner class Wallet(val isTestnet: Boolean) {
        private val path = if (isTestnet) "m/84'/1'/0'" else "m/84'/0'/0'"
        private val accountPath = KeyPath(path)
        private val scope get() = singleSigScope(path)
        val name = if (isTestnet) "testnet" else "mainnet"

        fun key(branch: Long, index: Long): PublicKey =
            master.derivePrivateKey(accountPath.append(listOf(branch, index))).publicKey

        fun claim(branch: Long, index: Long): Map<PublicKey, KeyPathWithMaster> =
            mapOf(key(branch, index) to KeyPathWithMaster(fingerprint, accountPath.append(listOf(branch, index))))

        /** This wallet's change address 0. */
        val change: ByteArray = Script.write(Script.pay2wpkh(key(1, 0)))

        private val prevTx = Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
            listOf(TxOut(Satoshi(100_000), Script.pay2wpkh(key(0, 0)))),
            0
        )

        /** A PSBT paying [txOuts], whose output maps carry [claims] (by output index; none: no entry). */
        fun psbt(txOuts: List<TxOut>, claims: Map<Int, Map<PublicKey, KeyPathWithMaster>> = emptyMap()): Psbt {
            val input = Input.WitnessInput.PartiallySignedWitnessInput(
                prevTx.txOut[0], prevTx, null, emptyMap(), claim(0, 0),
                null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
            )
            val tx = Transaction(2, listOf(TxIn(OutPoint(prevTx, 0L), ByteVector.empty, 0xfffffffdL)), txOuts, 0)
            val outputs = txOuts.indices.map { Output.UnspecifiedOutput(claims[it] ?: emptyMap(), null, emptyMap(), emptyList()) }
            return Psbt(Global(0, tx, emptyList(), emptyList()), listOf(input), outputs)
        }

        /** A PSBT paying 1,000 sat to each of [scripts], then the rest less a fee to this wallet's change. */
        fun paying(vararg scripts: ByteArray): Psbt =
            psbt(scripts.map { TxOut(Satoshi(1_000), it) } + TxOut(Satoshi(90_000), change))

        /** The refusal at review and at signing, which must be the same; null when both sign. */
        fun refusal(psbt: Psbt): SigningRefusal? {
            val atReview = SigningGate.check(psbt, walletKey(master, isTestnet), scope).left
            val signed = PsbtSigner.signParsedPsbt(psbt, walletKey(master, isTestnet), scope = scope)
            if (atReview == null) {
                assertTrue("$name: the review offers Sign, so the signer signs: $signed", signed is Either.Right)
                assertEquals(name, 1, (signed as Either.Right).value.inputs[0].partialSigs.size)
                return null
            }
            assertTrue("$name: the review refuses, so the signer signs nothing: $signed", signed is Either.Left)
            assertEquals(name, atReview, (signed as Either.Left).value)
            return atReview
        }

        /** What the review shows for each output of [psbt]. */
        fun shown(psbt: Psbt): List<String> =
            PsbtAnalyzer.getPsbtDetails(psbt, isTestnet = isTestnet)!!.outputs.map { it.address }

        val chainHash get() = io.github.yojen7.permafrost.signer.chainHash(isTestnet)
    }

    private val wallets = listOf(Wallet(isTestnet = false), Wallet(isTestnet = true))

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** A witness program: [versionOp] (`OP_0`, or `OP_1`..`OP_16` as 0x51..0x60) and a direct push of [size] bytes. */
    private fun program(versionOp: Int, size: Int, fill: Int = 0x11): ByteArray =
        byteArrayOf(versionOp.toByte(), size.toByte()) + ByteArray(size) { fill.toByte() }

    /** `OP_1 <0x4e73>` */
    private val anchor = byteArrayOf(0x51, 0x02, 0x4e, 0x73)
    private val opTrue = byteArrayOf(0x51)
    private val opReturn = byteArrayOf(0x6a)
    private val opReturnWithData = byteArrayOf(0x6a, 0x04) + "data".toByteArray()
    private val bareMultisig = Script.write(Script.createMultiSigMofN(1, listOf(stranger)))

    /** `<33-byte key> OP_CHECKSIG` */
    private val p2pk = byteArrayOf(0x21) + stranger.value.toByteArray() + byteArrayOf(0xac.toByte())

    private val onlyFive =
        "Permafrost pays only standard addresses (P2PKH, P2SH, P2WPKH, P2WSH and P2TR). Check the " +
            "address in Sparrow and make the transaction again."

    private fun taprootLength(size: Int) =
        "This output is not a Taproot address, though it starts like one: it holds $size bytes where a " +
            "Taproot address holds exactly 32. Anyone can take coins sent to it. $onlyFive"

    private fun futureVersion(version: Int) =
        "This output pays a segwit version $version address, a kind Bitcoin has no rules for yet. Until it " +
            "has, anyone can take coins sent to it. $onlyFive"

    private fun segwitLength(size: Int) =
        "This output looks like a native segwit address but is not one: it holds $size bytes where such an " +
            "address holds 20 or 32. No one can ever spend coins sent to it, so they would be lost. $onlyFive"

    private val lookalike =
        "This output pays a script that looks like an address but is not one, so its coins would not go to " +
            "that address: anyone could take them, or they could be lost. $onlyFive"

    private val dataOutput =
        "This output carries data (OP_RETURN) and pays no address. Any coins sent to it are lost. $onlyFive"

    private val bareScript =
        "This output pays a bare script, not an address. Its coins could be taken by anyone, or lost. $onlyFive"

    /** [script] as output #0 is refused with [reason], on both networks, and is not shown as an address. */
    private fun assertRefused(label: String, script: ByteArray, reason: String, amount: Long = 1_000) {
        for (wallet in wallets) {
            val psbt = wallet.psbt(listOf(TxOut(Satoshi(amount), script), TxOut(Satoshi(90_000), wallet.change)))
            val refusal = wallet.refusal(psbt)
            assertEquals("$label, ${wallet.name}", "Output #0: $reason", refusal?.message)
            assertEquals("$label, ${wallet.name}", listOf(0), refusal!!.outputs.map { it.outputIndex })
            assertTrue("$label, ${wallet.name}: refused for its inputs", refusal.inputs.isEmpty())
            assertNotAnAddress("$label, ${wallet.name}", wallet.shown(psbt)[0])
        }
    }

    private fun assertNotAnAddress(label: String, shown: String) {
        assertTrue("$label: shown as '$shown'", shown == "Unknown" || shown.startsWith("Non-standard script: "))
        for (network in wallets) {
            assertTrue("$label: '$shown' reads as an address", Bitcoin.addressToPublicKeyScript(network.chainHash, shown) is Either.Left)
        }
    }

    // ==================== The five address types ====================

    @Test
    fun eachOfTheFiveAddressTypesIsSignedAndShownAsItsAddress() {
        val allowed = listOf(
            Triple("P2PKH", Script.write(Script.pay2pkh(stranger)), "1" to listOf("m", "n")),
            Triple("P2SH", Script.write(Script.pay2sh(Script.pay2wpkh(stranger))), "3" to listOf("2")),
            Triple("P2WPKH", Script.write(Script.pay2wpkh(stranger)), "bc1q" to listOf("tb1q")),
            Triple("P2WSH", Script.write(Script.pay2wsh(Script.pay2wpkh(stranger))), "bc1q" to listOf("tb1q")),
            Triple("P2TR", byteArrayOf(0x51, 0x20) + XonlyPublicKey(stranger).value.toByteArray(), "bc1p" to listOf("tb1p")),
        )
        // The scripts are the templates of the rule's table, byte for byte
        assertEquals(listOf(25, 23, 22, 34, 34), allowed.map { it.second.size })
        for (wallet in wallets) {
            for ((type, script, prefixes) in allowed) {
                val label = "$type, ${wallet.name}"
                val psbt = wallet.paying(script)
                assertNull(label, wallet.refusal(psbt))

                val shown = wallet.shown(psbt)[0]
                val address = (Bitcoin.addressFromPublicKeyScript(wallet.chainHash, Script.parse(script)) as Either.Right).value
                assertEquals(label, address, shown)
                val expectedPrefixes = if (wallet.isTestnet) prefixes.second else listOf(prefixes.first)
                assertTrue("$label: '$shown'", expectedPrefixes.any { shown.startsWith(it) })
            }
            // All five in one transaction
            assertNull(wallet.name, wallet.refusal(wallet.paying(*allowed.map { it.second }.toTypedArray())))
        }
    }

    // ==================== Version 1, not 32 bytes: anyone can spend ====================

    @Test
    fun fiveVersion1ProgramsOf20BytesAreRefusedTogether() {
        // The incident's shape: five outputs, each `OP_1 <20 bytes>`
        val incident = (1..5).map { program(0x51, 20, fill = it) }
        for (wallet in wallets) {
            val psbt = wallet.paying(*incident.toTypedArray())
            val refusal = wallet.refusal(psbt)
            assertEquals(
                wallet.name,
                "Outputs #0 to #4: These outputs are not Taproot addresses, though they start like one: they " +
                    "don't hold exactly 32 bytes, as a Taproot address does. Anyone can take coins sent to them. " +
                    onlyFive,
                refusal?.message
            )
            assertEquals(wallet.name, listOf(0, 1, 2, 3, 4), refusal!!.outputs.map { it.outputIndex })
        }
    }

    @Test
    fun aVersion1ProgramOf20BytesIsRefused() {
        assertRefused("v1, 20 bytes", program(0x51, 20), taprootLength(20))
    }

    @Test
    fun aVersion1ProgramOf31BytesIsRefused() {
        assertRefused("v1, 31 bytes", program(0x51, 31), taprootLength(31))
    }

    @Test
    fun aVersion1ProgramOf33BytesIsRefused() {
        assertRefused("v1, 33 bytes", program(0x51, 33), taprootLength(33))
    }

    @Test
    fun aVersion1ProgramOfTheShortestAndLongestLengthsIsRefused() {
        assertRefused("v1, 2 bytes", program(0x51, 2), taprootLength(2))
        // Pay to anchor, which coordinators add for fee bumping: anyone can spend it, by design
        assertRefused("pay to anchor", anchor, taprootLength(2))
        assertRefused("v1, 40 bytes", program(0x51, 40), taprootLength(40))
    }

    // ==================== P2TR whose 32 bytes are no key: no one can spend ====================

    private val taprootInvalidKey =
        "This output pays a Taproot address whose key isn't valid. Coins sent to it could never be spent. " +
            "Check the address in Sparrow and make the transaction again."

    private fun p2tr(x: ByteArray) = byteArrayOf(0x51, 0x20) + x

    @Test
    fun aTaprootOutputWhose32BytesAreNoKeyIsRefused() {
        val noKeys = listOf(
            // The invalid key of the secp256k1 tests (parseInvalidPublicKey): past the field's size
            "ff x 32" to ByteArray(32) { 0xff.toByte() },
            // Below the field's size, but no point has it: 5^3 + 7 is no square modulo p
            "x = 5" to ByteArray(32).also { it[31] = 5 },
        )
        for ((label, x) in noKeys) for (wallet in wallets) {
            val refusal = wallet.refusal(wallet.paying(p2tr(x)))
            assertEquals("$label, ${wallet.name}", "Output #0: $taprootInvalidKey", refusal?.message)
            assertEquals(listOf(0), refusal!!.outputs.map { it.outputIndex })
            assertTrue(refusal.inputs.isEmpty())
        }
        // Two such outputs read as one paragraph
        for (wallet in wallets) {
            val refusal = wallet.refusal(wallet.paying(*noKeys.map { p2tr(it.second) }.toTypedArray()))
            assertEquals(
                wallet.name,
                "Outputs #0 and #1: These outputs pay Taproot addresses whose keys aren't valid. Coins sent to " +
                    "them could never be spent. Check the address in Sparrow and make the transaction again.",
                refusal?.message
            )
        }
    }

    @Test
    fun aTaprootOutputWhose32BytesAreAKeyIsSigned() {
        for (x in listOf(
            // The generator's x (BIP-350's bc1p0xlx… vector), and BIP-86's key of the test mnemonic at m/86'/0'/0'/1/0
            "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798",
            "882d74e5d0572d5a816cef0041a96b6c1de832f6f9676d9605c44d5e9a97d3dc",
        )) for (wallet in wallets) {
            assertNull("$x, ${wallet.name}", wallet.refusal(wallet.paying(p2tr(ByteVector(x).toByteArray()))))
        }
    }

    // ==================== Versions 2 to 16: anyone can spend ====================

    @Test
    fun everyVersionFrom2To16IsRefusedAtEveryLength() {
        for (version in 2..16) {
            for (size in listOf(2, 20, 32, 40)) {
                assertRefused("v$version, $size bytes", program(0x50 + version, size), futureVersion(version))
            }
        }
    }

    // ==================== Version 0, not 20 or 32 bytes: no one can spend ====================

    @Test
    fun aVersion0ProgramThatIsNot20Or32BytesIsRefused() {
        for (size in listOf(2, 16, 25, 40)) {
            val script = program(0x00, size)
            assertRefused("v0, $size bytes", script, segwitLength(size))
            for (wallet in wallets) {
                assertEquals("v0, $size bytes", "Non-standard script: ${script.hex()}", wallet.shown(wallet.paying(script))[0])
            }
        }
    }

    // ==================== The shape of an address, with a longer push ====================

    @Test
    fun everyAddressTemplateWithAWiderPushIsRefused() {
        // `OP_0 OP_PUSHDATA1 0x14 <hash160>` is no witness program, so anyone can spend it, and the
        // address it resembles isn't where its coins go
        val p2wpkh = Script.write(Script.pay2wpkh(stranger))
        for ((label, script) in listOf(
            "P2WPKH, OP_PUSHDATA1" to widenPush(p2wpkh, 1),
            "P2WPKH, OP_PUSHDATA2" to widenPush(p2wpkh, 1, 0x4d),
            "P2WPKH, OP_PUSHDATA4" to widenPush(p2wpkh, 1, 0x4e),
            "P2WSH" to widenPush(Script.write(Script.pay2wsh(ByteArray(10) { 7 })), 1),
            "P2TR" to widenPush(p2tr(XonlyPublicKey(stranger).value.toByteArray()), 1),
            "P2PKH" to widenPush(Script.write(Script.pay2pkh(stranger)), 2),
            "P2SH" to widenPush(Script.write(Script.pay2sh(Script.pay2wpkh(stranger))), 1),
            "pay to anchor" to widenPush(anchor, 1),
            "v1, 40 bytes" to widenPush(program(0x51, 40), 1),
            "v16, 2 bytes" to widenPush(program(0x60, 2), 1),
        )) {
            assertRefused(label, script, lookalike)
        }
    }

    @Test
    fun aWidenedCopyOfTheWalletsChangeIsRefusedWithOrWithoutThePreviousTransaction() {
        for (wallet in wallets) {
            val psbt = wallet.psbt(
                listOf(TxOut(Satoshi(1_000), Script.write(Script.pay2wpkh(stranger))), TxOut(Satoshi(90_000), widenPush(wallet.change, 1)))
            )
            val input = psbt.inputs.single() as Input.WitnessInput.PartiallySignedWitnessInput
            for (spend in listOf(psbt, psbt.copy(inputs = listOf(input.copy(nonWitnessUtxo = null))))) {
                assertEquals(wallet.name, SigningRefusal.ofOutputs(listOf(OutputSigningRefusal.AddressLookalike(1))), wallet.refusal(spend))
            }
        }
    }

    // ==================== Scripts with no address ====================

    @Test
    fun opTrueIsRefused() {
        assertRefused("OP_TRUE", opTrue, bareScript)
    }

    @Test
    fun opReturnWithNoAmountIsRefused() {
        assertRefused("OP_RETURN, 0 sat", opReturn, dataOutput, amount = 0)
        assertRefused("OP_RETURN with data, 0 sat", opReturnWithData, dataOutput, amount = 0)
    }

    @Test
    fun opReturnWithOneSatoshiIsRefused() {
        assertRefused("OP_RETURN, 1 sat", opReturn, dataOutput, amount = 1)
        assertRefused("OP_RETURN with data, 1 sat", opReturnWithData, dataOutput, amount = 1)
    }

    @Test
    fun aBareOneOfOneMultisigIsRefused() {
        assertRefused("bare 1-of-1 multisig", bareMultisig, bareScript)
    }

    @Test
    fun aBarePublicKeyIsRefused() {
        assertRefused("P2PK", p2pk, bareScript)
    }

    @Test
    fun anEmptyScriptAndOneThatCannotBeParsedAreRefused() {
        assertRefused("empty", byteArrayOf(), bareScript)
        // A push that runs past the end of the script
        assertRefused("truncated push", byteArrayOf(0x4c, 0x20, 0x01), bareScript)
    }

    // ==================== An address type with one byte wrong ====================

    @Test
    fun aScriptOneByteFromAnAddressTypeIsRefused() {
        val p2tr = byteArrayOf(0x51, 0x20) + XonlyPublicKey(stranger).value.toByteArray()
        val p2wpkh = Script.write(Script.pay2wpkh(stranger))
        val p2pkh = Script.write(Script.pay2pkh(stranger))
        val p2sh = Script.write(Script.pay2sh(Script.pay2wpkh(stranger)))
        for ((label, script) in listOf(
            "P2TR and a trailing byte" to p2tr + byteArrayOf(0x51),
            "P2WPKH and a trailing byte" to p2wpkh + byteArrayOf(0x00),
            "P2TR under OP_1NEGATE" to byteArrayOf(0x4f) + p2tr.copyOfRange(1, p2tr.size),
            "P2PKH ending in OP_CHECKSIGVERIFY" to p2pkh.copyOfRange(0, 24) + byteArrayOf(0xad.toByte()),
            "P2PKH without OP_DUP" to p2pkh.copyOfRange(1, 25),
            "P2SH ending in OP_EQUALVERIFY" to p2sh.copyOfRange(0, 22) + byteArrayOf(0x88.toByte()),
            "P2SH with OP_HASH256" to byteArrayOf(0xaa.toByte()) + p2sh.copyOfRange(1, 23),
        )) {
            assertRefused(label, script, bareScript)
        }
    }

    // ==================== Which reason, and for which outputs ====================

    @Test
    fun anOutputThatIsNotAnAddressIsRefusedAsSuchWhateverThePsbtClaims() {
        for (wallet in wallets) {
            // `OP_1 <the change key's hash>`, declared as this wallet's change
            val script = byteArrayOf(0x51, 0x14) + wallet.change.copyOfRange(2, 22)
            val psbt = wallet.psbt(
                listOf(TxOut(Satoshi(1_000), Script.write(Script.pay2wpkh(stranger))), TxOut(Satoshi(90_000), script)),
                claims = mapOf(1 to wallet.claim(1, 0)),
            )
            assertEquals(wallet.name, "Output #1: ${taprootLength(20)}", wallet.refusal(psbt)?.message)
        }
    }

    @Test
    fun eachReasonNamesItsOutputs() {
        for (wallet in wallets) {
            val psbt = wallet.psbt(
                listOf(
                    TxOut(Satoshi(1_000), program(0x51, 20)),
                    TxOut(Satoshi(0), opReturnWithData),
                    TxOut(Satoshi(1_000), Script.write(Script.pay2wpkh(stranger))),
                    TxOut(Satoshi(1_000), program(0x52, 32)),
                    TxOut(Satoshi(1_000), bareMultisig),
                    TxOut(Satoshi(1_000), p2pk),
                    TxOut(Satoshi(80_000), wallet.change),
                    // Someone else's address, declared as this wallet's change
                    TxOut(Satoshi(1_000), Script.write(Script.pay2wpkh(stranger))),
                ),
                claims = mapOf(6 to wallet.claim(1, 0), 7 to wallet.claim(1, 1)),
            )
            assertEquals(
                wallet.name,
                listOf(
                    "Output #0: ${taprootLength(20)}",
                    "Output #1: $dataOutput",
                    "Output #3: ${futureVersion(2)}",
                    "Outputs #4 and #5: These outputs pay bare scripts, not addresses. Their coins could be taken " +
                        "by anyone, or lost. $onlyFive",
                    "Output #7: The PSBT marks this output as this wallet's, but it doesn't pay this wallet: " +
                        "someone may be trying to pass off their address as your change. Don't use this " +
                        "transaction, and check the computer that made it.",
                ).joinToString("\n\n"),
                wallet.refusal(psbt)?.message
            )
        }
    }
}

/**
 * [script] with its direct push at [at] (a length byte below 0x4c) rewritten with [opcode]:
 * OP_PUSHDATA1 (`4c n`), OP_PUSHDATA2 (`4d n 00`) or OP_PUSHDATA4 (`4e n 00 00 00`).
 */
internal fun widenPush(script: ByteArray, at: Int, opcode: Int = 0x4c): ByteArray {
    val length = script[at]
    val prefix = when (opcode) {
        0x4c -> byteArrayOf(0x4c, length)
        0x4d -> byteArrayOf(0x4d, length, 0)
        0x4e -> byteArrayOf(0x4e, length, 0, 0, 0)
        else -> error("not a pushdata opcode")
    }
    return script.copyOfRange(0, at) + prefix + script.copyOfRange(at + 1, script.size)
}
