package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.Signed
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.internal.PsbtAnalyzer
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.OP_1
import io.github.yojen7.permafrost.btc.OP_2
import io.github.yojen7.permafrost.btc.OP_PUSHDATA
import io.github.yojen7.permafrost.btc.ScriptElt
import io.github.yojen7.permafrost.btc.ScriptWitness
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.psbt.TaprootBip32DerivationPath
import io.github.yojen7.permafrost.btc.psbt.signerCheckVectors
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.XonlyPublicKey
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.btc.createMultiSigMofN
import io.github.yojen7.permafrost.btc.pay2sh
import io.github.yojen7.permafrost.btc.pay2wsh
import io.github.yojen7.permafrost.secp256k1.Secp256k1Exception
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A single-sig wallet signs only its own coins, all or nothing. Every input must be a coin of this
 * wallet: it names exactly one key of this seed, on the wallet's own receive or change branch,
 * and the coin's script (P2WPKH) pays that key. Every such input is signed; when any input is not
 * one, nothing is, and the refusal names it.
 *
 * One seed can hold many wallets (accounts, address types) and be a multisig cosigner elsewhere,
 * and a PSBT that declares a path under the seed's fingerprint used to be signed with whatever key
 * that path gave. Inputs that are not the wallet's used to be skipped while the rest were signed.
 *
 * Every case signs within the scope `Signer.sign` passes to the signer ([singleSigScope]).
 */
class SignWithinAccountTest {

    private val master = Kat06.master
    private val fingerprint = master.fingerprint()

    private fun key(path: String): PublicKey = master.derivePrivateKey(KeyPath(path)).publicKey
    private fun claim(path: String, pub: PublicKey = key(path)) = mapOf(pub to KeyPathWithMaster(fingerprint, KeyPath(path)))

    private fun prevTx(script: List<ScriptElt>, salt: Long = 0) = Transaction(
        2,
        listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), salt), ByteVector.empty, 0xffffffffL)),
        listOf(TxOut(Satoshi(100_000), script)),
        0
    )

    private fun witnessInput(
        prevTx: Transaction,
        claims: Map<PublicKey, KeyPathWithMaster>,
        redeemScript: List<ScriptElt>? = null,
        witnessScript: List<ScriptElt>? = null,
        taprootClaim: Pair<XonlyPublicKey, TaprootBip32DerivationPath>? = null,
        sighashType: Int? = null,
    ) = Input.WitnessInput.PartiallySignedWitnessInput(
        prevTx.txOut[0], prevTx, sighashType, emptyMap(), claims, redeemScript, witnessScript,
        emptySet(), emptySet(), emptySet(), emptySet(), null,
        taprootClaim?.let { mapOf(it) } ?: emptyMap(), taprootClaim?.first, emptyList()
    )

    private fun legacyInput(prevTx: Transaction, claims: Map<PublicKey, KeyPathWithMaster>) =
        Input.NonWitnessInput.PartiallySignedNonWitnessInput(
            prevTx, 0, null, emptyMap(), claims, null, emptySet(), emptySet(), emptySet(), emptySet(), emptyList()
        )

    private fun psbt(vararg spends: Pair<Transaction, Input>): Psbt {
        val tx = Transaction(
            2,
            spends.map { (prevTx, _) -> TxIn(OutPoint(prevTx, 0L), ByteVector.empty, 0xfffffffdL) },
            listOf(TxOut(Satoshi(90_000L * spends.size), Script.pay2wpkh(payee))),
            0
        )
        return Psbt(
            Global(0, tx, emptyList(), emptyList()),
            spends.map { it.second },
            listOf(Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()))
        )
    }

    private val payee = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed("zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong".split(" "), "")
    ).derivePrivateKey(KeyPath("m/84'/0'/0'/0/9")).publicKey

    /** A P2WPKH spend of the key at [path], declared as [declared] (or not at all). */
    private fun p2wpkhSpend(path: String, declared: String? = path, salt: Long = 0): Pair<Transaction, Input> {
        val prevTx = prevTx(Script.pay2wpkh(key(path)), salt)
        return prevTx to witnessInput(prevTx, declared?.let { claim(it, key(path)) } ?: emptyMap())
    }

    /** A P2WPKH coin of someone else, declaring no key of this seed. */
    private fun foreignSpend(salt: Long = 0): Pair<Transaction, Input> {
        val prevTx = prevTx(Script.pay2wpkh(payee), salt)
        return prevTx to witnessInput(prevTx, emptyMap())
    }

    /**
     * A spend of a Taproot output to the key at [path], declared by its Taproot derivation (as a
     * Taproot wallet would), or as an ordinary key when [asBip32].
     */
    private fun p2trSpend(path: String, asBip32: Boolean = false): Pair<Transaction, Input> {
        val internalKey = XonlyPublicKey(key(path))
        val prevTx = prevTx(listOf(OP_1, OP_PUSHDATA(internalKey.value)))
        if (asBip32) return prevTx to witnessInput(prevTx, claim(path))
        return prevTx to witnessInput(prevTx, emptyMap(), taprootClaim = internalKey to TaprootBip32DerivationPath(emptyList(), fingerprint, KeyPath(path)))
    }

    private fun p2pkhSpend(path: String): Pair<Transaction, Input> {
        val prevTx = prevTx(Script.pay2pkh(key(path)))
        return prevTx to legacyInput(prevTx, claim(path))
    }

    /**
     * Signs as `Signer.sign` does for the wallet at [accountPath], within the
     * scope it passes: the wallet's own.
     */
    private fun sign(psbt: Psbt, accountPath: String = "m/84'/0'/0'") =
        PsbtSigner.signParsedPsbt(
            psbt, walletKey(master, accountPath.startsWith("m/84'/1'/")),
            scope = singleSigScope(accountPath),
        )

    /** The same from the PSBT's bytes, through the door the app uses, for the wallet at m/84'/0'/0'. */
    private fun signBytes(psbt: Psbt) = Signer.sign(Psbt.write(psbt).toByteArray(), walletKey(master))

    private fun signedInputs(result: Either<SigningRefusal, Psbt>): List<Int> =
        (result as? Either.Right)?.value?.inputs?.withIndex()
            ?.filter { (_, input) -> input.partialSigs.isNotEmpty() || input.taprootKeySignature != null }
            ?.map { it.index } ?: emptyList()

    /** The refusal; fails when anything was signed. */
    private fun refusal(label: String, result: Either<SigningRefusal, Psbt>): SigningRefusal {
        assertTrue("$label: signed: $result", result is Either.Left)
        return (result as Either.Left).value
    }

    private fun refusals(result: Either<SigningRefusal, Psbt>): List<InputSigningRefusal> = refusal("", result).inputs

    /** Nothing is signed, and input 0 alone is refused, naming [path]. */
    private fun assertRefused(label: String, result: Either<SigningRefusal, Psbt>, path: String) {
        val refusal = refusal(label, result).inputs.singleOrNull()
        assertTrue("$label: one refusal for input 0, as outside the wallet: $result", refusal is InputSigningRefusal.OutsideWallet && refusal.inputIndex == 0)
        assertTrue("$label: the refusal names $path: ${refusal?.message}", refusal!!.message.contains(path))
    }

    /** Nothing is signed, and the whole PSBT is refused for an input that isn't native segwit. */
    private fun assertUnsupported(label: String, psbt: Psbt) {
        val expected = SigningRefusal(PsbtAnalyzer.UNSUPPORTED_INPUT_REFUSAL)
        assertEquals(label, expected, refusal(label, sign(psbt)))
        assertEquals("$label, from bytes", Signed.Refused(expected), signBytes(psbt))
    }

    // ========== Own coins only ==========

    @Test
    fun anotherAccountsCoinIsRefused() {
        assertRefused("account 1", sign(psbt(p2wpkhSpend("m/84'/0'/1'/0/0"))), "m/84'/0'/1'/0/0")
    }

    @Test
    fun coinsOfOneOtherAccountSayWhichToSwitchTo() {
        val one = p2wpkhSpend("m/84'/0'/1'/0/0")
        fun message(vararg spends: Pair<Transaction, Input>) = refusal("", sign(psbt(*spends))).let { it.message to it.otherAccount }

        assertEquals("This coin belongs to account 1. Switch to account 1, then scan again." to 1L, message(one))
        assertEquals(
            "These coins belong to account 1. Switch to account 1, then scan again." to 1L,
            message(one, p2wpkhSpend("m/84'/0'/1'/1/7", salt = 2)),
        )
        // The app opens 99 and no higher one
        assertEquals("This coin belongs to account 99. Switch to account 99, then scan again." to 99L, message(p2wpkhSpend("m/84'/0'/99'/0/0")))
        assertEquals(
            "This coin belongs to account 100. Permafrost opens only accounts 0 to 99, so it can't sign this transaction." to 100L,
            message(p2wpkhSpend("m/84'/0'/100'/0/0")),
        )
        // Not when switching would not settle it: two accounts, a coin of this one, someone else's coin,
        // and keys that are no account's address
        for (other in listOf(p2wpkhSpend("m/84'/0'/2'/0/0", salt = 2), p2wpkhSpend("m/84'/0'/0'/0/0", salt = 2), foreignSpend(salt = 2))) {
            assertEquals(null, message(one, other).second)
        }
        for (path in listOf("m/84'/0'/1'/2/0", "m/84'/0'/1'/0/0'", "m/84'/0'/1/0/0", "m/44'/0'/1'/0/0", "m/84'/0'/0'/2/0")) {
            assertEquals(path, null, message(p2wpkhSpend(path)).second)
        }
    }

    @Test
    fun anotherAddressTypesKeyIsRefused() {
        // A BIP-44 key, here in a P2WPKH coin: not on the wallet's branches
        assertRefused("BIP-44 key", sign(psbt(p2wpkhSpend("m/44'/0'/0'/0/0"))), "m/44'/0'/0'/0/0")
        // In its own script, the P2PKH coin is refused before keys are looked at
        assertUnsupported("BIP-44 coin", psbt(p2pkhSpend("m/44'/0'/0'/0/0")))
    }

    @Test
    fun theMasterKeyIsRefused() {
        val prevTx = prevTx(Script.pay2wpkh(master.publicKey))
        val spend = prevTx to witnessInput(prevTx, mapOf(master.publicKey to KeyPathWithMaster(fingerprint, KeyPath.empty)))
        assertRefused("master key", sign(psbt(spend)), "master key (m)")
    }

    @Test
    fun keysOffTheWalletsReceiveAndChangeBranchesAreRefused() {
        // Branch 2, a hardened branch, a hardened index, and one level deeper
        for (path in listOf("m/84'/0'/0'/2/0", "m/84'/0'/0'/0'/0", "m/84'/0'/0'/0/0'", "m/84'/0'/0'/0/0/0")) {
            val result = sign(psbt(p2wpkhSpend(path)))
            assertRefused(path, result, path)
            assertTrue(path, refusals(result).single() is InputSigningRefusal.OutsideWallet)
        }
    }

    @Test
    fun aCoinThatNamesNoKeyOfThisSeedIsRefused() {
        // Someone else's coin, and one of ours that the PSBT declares no key for: no search of the
        // wallet's addresses finds it
        for ((label, spend) in listOf("foreign" to foreignSpend(), "undeclared" to p2wpkhSpend("m/84'/0'/0'/1/2", declared = null))) {
            assertEquals(label, listOf(InputSigningRefusal.NotThisWallet(0)), refusals(sign(psbt(spend))))
        }
    }

    @Test
    fun oneCoinThatIsNotTheWalletsRefusesTheWholeTransaction() {
        // Input 0 is the wallet's own; input 1 is another account's, or someone else's
        for (other in listOf(p2wpkhSpend("m/84'/0'/1'/0/0", salt = 2), foreignSpend(salt = 2))) {
            val result = sign(psbt(p2wpkhSpend("m/84'/0'/0'/1/7", salt = 1), other))
            assertEquals("$result", emptyList<Int>(), signedInputs(result))
            assertEquals(listOf(1), refusals(result).map { it.inputIndex })
        }
    }

    @Test
    fun aKeyDeclaredAtAPathThatDoesNotDeriveItIsRefused() {
        // Declared under account 0, where it doesn't derive; no sweep looks for it elsewhere
        val result = sign(psbt(p2wpkhSpend("m/84'/0'/1'/0/3", declared = "m/84'/0'/0'/0/3")))
        assertEquals(listOf(InputSigningRefusal.KeyMismatch(0, "m/84'/0'/0'/0/3")), refusals(result))
    }

    @Test
    fun theWalletsOwnCoinDeclaredAtAnotherAccountIsRefused() {
        // A coordinator that rewrote the account: the declared path is off the wallet's branches
        val result = sign(psbt(p2wpkhSpend("m/84'/0'/0'/0/3", declared = "m/84'/0'/5'/0/3")))
        assertRefused("rewritten account", result, "m/84'/0'/5'/0/3")
    }

    @Test
    fun ourKeyDeclaredOnSomeoneElsesScriptIsAKeyMismatch() {
        // The coin pays someone else's key; the PSBT names one of ours for it
        val prevTx = prevTx(Script.pay2wpkh(payee))
        val psbt = psbt(prevTx to witnessInput(prevTx, claim("m/84'/0'/0'/0/0")))
        val expected = listOf(InputSigningRefusal.KeyMismatch(0, "m/84'/0'/0'/0/0"))
        assertEquals(expected, refusals(sign(psbt)))
        assertEquals(Signed.Refused(SigningRefusal.of(expected)), signBytes(psbt))
    }

    @Test
    fun aMultisigCoinOfTheSameSeedIsRefused() {
        // Permafrost has no multisig wallets: a P2WSH input refuses the whole PSBT
        val others = listOf(
            "legal winner thank year wave sausage worth useful legal winner thank yellow",
            "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong",
        ).map { DeterministicWallet.generate(io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(it.split(" "), "")).derivePrivateKey(KeyPath("m/48'/0'/0'/2'/0/0")).publicKey }
        val path = "m/48'/0'/0'/2'/0/0"
        val witnessScript = Script.createMultiSigMofN(2, (others + key(path)).sortedBy { it.value.toHex() })
        val prevTx = prevTx(Script.pay2wsh(witnessScript))
        assertUnsupported("multisig", psbt(prevTx to witnessInput(prevTx, claim(path), witnessScript = witnessScript)))
    }

    @Test
    fun theWalletsOwnKeyInAScriptItDoesNotMakeIsRefused() {
        val path = "m/84'/0'/0'/0/0"
        assertUnsupported("P2PKH", psbt(p2pkhSpend(path)))

        val witnessScript = Script.createMultiSigMofN(1, listOf(key(path)))
        val prevTx = prevTx(Script.pay2wsh(witnessScript))
        assertUnsupported("P2WSH", psbt(prevTx to witnessInput(prevTx, claim(path), witnessScript = witnessScript)))

        // The script a BIP-49 wallet would make for the same key
        val redeemScript = Script.pay2wpkh(key(path))
        val nestedPrevTx = prevTx(Script.pay2sh(redeemScript))
        assertUnsupported("P2SH-P2WPKH", psbt(nestedPrevTx to witnessInput(nestedPrevTx, claim(path), redeemScript = redeemScript)))

        // The key's hash in a witness program of version 2, not 0
        val futurePrevTx = prevTx(listOf(OP_2, OP_PUSHDATA(key(path).hash160())))
        assertUnsupported("witness version 2", psbt(futurePrevTx to witnessInput(futurePrevTx, claim(path))))
    }

    @Test
    fun bip174sSignerCheckVectorsAreRefused() {
        // Each spends an input that isn't native segwit
        assertEquals(4, signerCheckVectors.size)
        signerCheckVectors.forEachIndexed { index, vector -> assertUnsupported("vector $index", Psbt.read(ByteVector(vector.hex)).right!!) }
    }

    @Test
    fun aTaprootInputIsNeverSigned() {
        assertUnsupported("Taproot derivation", psbt(p2trSpend("m/86'/0'/0'/0/0")))
        assertUnsupported("ordinary derivation", psbt(p2trSpend("m/84'/0'/0'/0/0", asBip32 = true)))
    }

    @Test
    fun anAlreadyFinalizedInputIsRefused() {
        // Its signature was made elsewhere: the wallet can't sign every input
        val prevTx = prevTx(Script.pay2wpkh(payee), salt = 2)
        val finalized = Input.WitnessInput.FinalizedWitnessInput(
            prevTx.txOut[0], prevTx, ScriptWitness(listOf(ByteVector("30"), payee.value)), null,
            emptySet(), emptySet(), emptySet(), emptySet(), emptyList()
        )
        val result = sign(psbt(p2wpkhSpend("m/84'/0'/0'/0/0", salt = 1), prevTx to finalized))
        assertEquals("$result", emptyList<Int>(), signedInputs(result))
        assertEquals(listOf(InputSigningRefusal.AlreadyFinalized(1)), refusals(result))
    }

    @Test
    fun manyInputsOfOtherAccountsAreDescribedInOneParagraph() {
        val result = sign(psbt(
            p2wpkhSpend("m/84'/0'/1'/0/0", salt = 1),
            p2wpkhSpend("m/84'/0'/1'/0/1", salt = 2),
            p2wpkhSpend("m/84'/0'/2'/1/5", salt = 3),
        ))
        assertEquals(3, refusals(result).size)
        val text = refusal("three inputs", result).message
        assertTrue(text, text.startsWith("Inputs #0 to #2: These inputs need keys"))
        assertTrue(text, text.contains("m/84'/0'/1'/0/0"))
        assertFalse(text, text.contains("\n"))
    }

    // ========== Several keys of this seed in one input ==========

    @Test
    fun anInputThatNamesTwoKeysOfThisSeedIsRefusedInEitherOrder() {
        // The coin pays the wallet's key at /0/0. Before, a second wallet-branch key listed first
        // was picked and vaultovich refused the input, while the other order signed.
        val own = "m/84'/0'/0'/0/0"
        val prevTx = prevTx(Script.pay2wpkh(key(own)))
        for (other in listOf("m/84'/0'/0'/0/1", "m/84'/0'/1'/0/0")) {
            for (claims in listOf(claim(other) + claim(own), claim(own) + claim(other))) {
                val result = sign(psbt(prevTx to witnessInput(prevTx, claims)))
                assertEquals("$other: ${claims.values}", listOf(InputSigningRefusal.SeveralKeys(0)), refusals(result))
            }
        }
    }

    @Test
    fun anEntryOfThisSeedsFingerprintThatDoesNotDeriveStillCountsAsAKey() {
        // The coin's own key, plus an entry under this seed's fingerprint whose path gives another key
        val own = "m/84'/0'/0'/0/0"
        val prevTx = prevTx(Script.pay2wpkh(key(own)))
        val bogus = claim("m/84'/0'/0'/0/5", pub = payee)
        val result = sign(psbt(prevTx to witnessInput(prevTx, claim(own) + bogus)))
        assertEquals(listOf(InputSigningRefusal.SeveralKeys(0)), refusals(result))
    }

    @Test
    fun anotherSeedsKeyBesideTheWalletsOwnIsNotCounted() {
        // Only entries under this seed's fingerprint name keys of this seed
        val own = "m/84'/0'/0'/0/0"
        val prevTx = prevTx(Script.pay2wpkh(key(own)))
        val strangers = mapOf(payee to KeyPathWithMaster(fingerprint xor 1L, KeyPath("m/84'/0'/0'/0/9")))
        val result = sign(psbt(prevTx to witnessInput(prevTx, strangers + claim(own))))
        assertEquals(listOf(0), signedInputs(result))
    }

    @Test
    fun anUnexpectedPublicKeyFailureIsNotAKeyMismatch() {
        val input = p2wpkhSpend("m/84'/0'/0'/0/0").second
        val scope = singleSigScope("m/84'/0'/0'")
        assertThrows(IllegalStateException::class.java) {
            scope.signingKey(0, input, master, fingerprint) { throw IllegalStateException("internal fault") }
        }
        assertEquals(
            Either.Left(InputSigningRefusal.KeyMismatch(0, "m/84'/0'/0'/0/0")),
            scope.signingKey(0, input, master, fingerprint) { throw Secp256k1Exception("bad key") },
        )
    }

    // ========== Sighash ==========

    @Test
    fun theGateItselfRefusesAnySighashTypeButAllAndWipesTheKeyItDerived() {
        // The gate is asked alone too, to see the key it derived
        val own = "m/84'/0'/0'/0/0"
        val prevTx = prevTx(Script.pay2wpkh(key(own)))
        val scope = singleSigScope("m/84'/0'/0'")
        // Defined for ECDSA but not SIGHASH_ALL, and not defined at all: SIGHASH_DEFAULT is Taproot's,
        // 0x101 has SIGHASH_ALL's low byte but the digest commits to all 32 bits, and the signed-parse
        // artefacts of PSBT_IN_SIGHASH_TYPE
        val types = listOf(0x02, 0x03, 0x81, 0x82, 0x83) +
            listOf(0x00, 0x80, 0x41, 0x84, 0x101, 0xFF, -1, Int.MIN_VALUE, Int.MAX_VALUE)
        for (type in types) {
            val label = "0x${type.toUInt().toString(16)}"
            val derived = ArrayList<PrivateKey>()
            val psbt = psbt(prevTx to witnessInput(prevTx, claim(own), sighashType = type))
            val expected = SigningRefusal.of(listOf(InputSigningRefusal.SighashNotAllowed(0, type)))
            val result = SigningGate.check(psbt, walletKey(master, false), scope = scope) { derived += it }
            assertEquals(label, Either.Left(expected), result)
            assertEquals("$label, from bytes", Signed.Refused(expected), signBytes(psbt))
            assertEquals(label, 1, derived.size)
            assertTrue(label, derived.single().value.toByteArray().all { it == 0.toByte() })
        }
        // SIGHASH_ALL stated outright passes the gate, which hands its key on unwiped
        val derived = ArrayList<PrivateKey>()
        val passed = SigningGate.check(
            psbt(prevTx to witnessInput(prevTx, claim(own), sighashType = SigHash.SIGHASH_ALL)), walletKey(master, false), scope = scope,
        ) { derived += it }
        assertEquals(listOf(0), signedInputs(sign(psbt(prevTx to witnessInput(prevTx, claim(own), sighashType = SigHash.SIGHASH_ALL)))))
        assertEquals(derived, passed.right)
        assertFalse(derived.single().value.toByteArray().all { it == 0.toByte() })
    }

    // ========== What is signed ==========

    @Test
    fun theWalletSignsEveryInputOfItsOwn() {
        assertEquals(listOf(0), signedInputs(sign(psbt(p2wpkhSpend("m/84'/0'/0'/0/0")))))
        assertEquals(listOf(0), signedInputs(sign(psbt(p2wpkhSpend("m/84'/0'/0'/1/7")))))
        val both = sign(psbt(p2wpkhSpend("m/84'/0'/0'/0/0", salt = 1), p2wpkhSpend("m/84'/0'/0'/1/7", salt = 2)))
        assertEquals(listOf(0, 1), signedInputs(both))
    }

    @Test
    fun noWalletOfAnotherAccountTypeHasASigningScope() {
        // Permafrost has only BIP-84 accounts: BIP-44, BIP-49, BIP-86 and BIP-352 are refused
        // before anything is signed, rather than read as native segwit
        // nor is a path of another shape: an unhardened element, one too short or too long
        val otherPurposes = listOf("m/44'/0'/0'", "m/49'/0'/0'", "m/86'/0'/0'", "m/352'/0'/0'", "m/84'/2'/0'")
        val otherShapes = listOf("m/84/0'/0'", "m/84'/0'/0", "m/84'/0'", "m/84'/0'/0'/0")
        for (accountPath in otherPurposes + otherShapes) {
            assertThrows(accountPath, IllegalArgumentException::class.java) { singleSigScope(accountPath) }
        }
    }

    // ========== The wallet's own network ==========

    @Test
    fun aCoinOfThisSeedOnTheOtherNetworkIsRefused() {
        // A transaction carries no network: a testnet wallet's signature for the seed's m/84'/0'/… key
        // is valid on mainnet, while its review writes every address as tb1…
        val mainnetCoin = sign(psbt(p2wpkhSpend("m/84'/0'/0'/0/3")), "m/84'/1'/0'")
        assertEquals(Either.Left(SigningRefusal(SigningGate.MAINNET_PSBT)), mainnetCoin)
        // Our mainnet key, with the coin type of its path rewritten: the path doesn't derive the key,
        // and no sweep looks for it elsewhere
        val rewritten = sign(psbt(p2wpkhSpend("m/84'/0'/0'/0/3", declared = "m/84'/1'/0'/0/3")))
        assertEquals(Either.Left(SigningRefusal(SigningGate.TESTNET_PSBT)), rewritten)
    }

    @Test
    fun aTestnetWalletSignsItsOwnAccountOnly() {
        val account = "m/84'/1'/0'"
        assertEquals(listOf(0), signedInputs(sign(psbt(p2wpkhSpend("$account/0/0")), account)))
        assertRefused("testnet account 1", sign(psbt(p2wpkhSpend("m/84'/1'/1'/0/0")), account), "m/84'/1'/1'/0/0")
    }
}
