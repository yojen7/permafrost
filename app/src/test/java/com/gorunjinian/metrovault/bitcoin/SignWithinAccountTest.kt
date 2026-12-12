package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.domain.service.bitcoin.WalletSigningService
import com.gorunjinian.metrovault.domain.service.psbt.PsbtSigner
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils
import com.gorunjinian.vaultovich.ByteVector
import com.gorunjinian.vaultovich.ByteVector32
import com.gorunjinian.vaultovich.Crypto
import com.gorunjinian.vaultovich.DataEntry
import com.gorunjinian.vaultovich.DeterministicWallet
import com.gorunjinian.vaultovich.Global
import com.gorunjinian.vaultovich.Input
import com.gorunjinian.vaultovich.KeyPath
import com.gorunjinian.vaultovich.KeyPathWithMaster
import com.gorunjinian.vaultovich.MnemonicCode
import com.gorunjinian.vaultovich.OutPoint
import com.gorunjinian.vaultovich.Output
import com.gorunjinian.vaultovich.Psbt
import com.gorunjinian.vaultovich.PublicKey
import com.gorunjinian.vaultovich.Satoshi
import com.gorunjinian.vaultovich.Script
import com.gorunjinian.vaultovich.ScriptElt
import com.gorunjinian.vaultovich.TaprootBip32DerivationPath
import com.gorunjinian.vaultovich.Transaction
import com.gorunjinian.vaultovich.TxId
import com.gorunjinian.vaultovich.TxIn
import com.gorunjinian.vaultovich.TxOut
import com.gorunjinian.vaultovich.XonlyPublicKey
import com.gorunjinian.vaultovich.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A single-sig wallet signs only its own coins: keys on its own receive and change branches, in
 * the script its address type makes for them.
 *
 * One seed can hold many wallets (accounts, address types) and be a multisig cosigner elsewhere,
 * and a PSBT that declares a path under the seed's fingerprint used to be signed with whatever key
 * that path gave: another account, a BIP-86 or BIP-44 key from a BIP-84 wallet, the master key, or
 * a multisig cosigner key. Each is now refused with the key's path, and the wallet's own inputs in
 * the same PSBT are still signed.
 *
 * Every case signs within the scope `WalletSigningService.signSingleSig` passes to the signer
 * ([WalletSigningService.singleSigScope]); the call itself takes base64, which these JVM tests
 * cannot decode.
 */
class SignWithinAccountTest {

    private val master = DeterministicWallet.generate(
        MnemonicCode.toSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "), "")
    )
    private val fingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey)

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
        unknown: List<DataEntry> = emptyList(),
    ) = Input.WitnessInput.PartiallySignedWitnessInput(
        prevTx.txOut[0], prevTx, null, emptyMap(), claims, redeemScript, witnessScript,
        emptySet(), emptySet(), emptySet(), emptySet(), null,
        taprootClaim?.let { mapOf(it) } ?: emptyMap(), taprootClaim?.first, unknown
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
        MnemonicCode.toSeed("zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong".split(" "), "")
    ).derivePrivateKey(KeyPath("m/84'/0'/0'/0/9")).publicKey

    /** A P2WPKH spend of the key at [path], declared as [declared] (or not at all). */
    private fun p2wpkhSpend(path: String, declared: String? = path, salt: Long = 0): Pair<Transaction, Input> {
        val prevTx = prevTx(Script.pay2wpkh(key(path)), salt)
        return prevTx to witnessInput(prevTx, declared?.let { claim(it, key(path)) } ?: emptyMap())
    }

    /**
     * A spend of the BIP-86 output of the key at [path], declared by its Taproot derivation (as a
     * Taproot wallet would), or as an ordinary key when [asBip32].
     */
    private fun p2trSpend(path: String, asBip32: Boolean = false): Pair<Transaction, Input> {
        val internalKey = XonlyPublicKey(key(path))
        val prevTx = prevTx(Script.pay2tr(internalKey.outputKey(Crypto.TaprootTweak.NoScriptTweak).first))
        if (asBip32) return prevTx to witnessInput(prevTx, claim(path))
        return prevTx to witnessInput(prevTx, emptyMap(), taprootClaim = internalKey to TaprootBip32DerivationPath(emptyList(), fingerprint, KeyPath(path)))
    }

    private fun p2pkhSpend(path: String): Pair<Transaction, Input> {
        val prevTx = prevTx(Script.pay2pkh(key(path)))
        return prevTx to legacyInput(prevTx, claim(path))
    }

    /**
     * Signs as `WalletSigningService.signSingleSig` does for the wallet at [accountPath], within the
     * scope it passes: the wallet's own.
     */
    private fun sign(psbt: Psbt, accountPath: String = "m/84'/0'/0'") =
        PsbtSigner.signParsedPsbt(
            psbt, master, isTestnet = DerivationPaths.isTestnet(accountPath),
            scope = WalletSigningService.singleSigScope(accountPath),
        )

    private fun signedInputs(result: Either<List<InputSigningRefusal>, PsbtSigner.ParsedSigningResult>): List<Int> =
        (result as? Either.Right)?.value?.psbt?.inputs?.withIndex()
            ?.filter { (_, input) -> input.partialSigs.isNotEmpty() || input.taprootKeySignature != null }
            ?.map { it.index } ?: emptyList()

    private fun refusals(result: Either<List<InputSigningRefusal>, PsbtSigner.ParsedSigningResult>): List<InputSigningRefusal> =
        when (result) {
            is Either.Left -> result.value
            is Either.Right -> result.value.refusals
        }

    /** Nothing is signed, and input 0 is refused naming [path]. */
    private fun assertRefused(label: String, result: Either<List<InputSigningRefusal>, PsbtSigner.ParsedSigningResult>, path: String) {
        assertEquals("$label signed: $result", emptyList<Int>(), signedInputs(result))
        val refusal = refusals(result).singleOrNull()
        assertTrue("$label: one refusal for input 0: ${refusals(result)}", refusal?.inputIndex == 0)
        assertTrue("$label: the refusal names $path: ${refusal?.message}", refusal!!.message.contains(path))
    }

    @Test
    fun anotherAccountsCoinIsRefused() {
        assertRefused("account 1", sign(psbt(p2wpkhSpend("m/84'/0'/1'/0/0"))), "m/84'/0'/1'/0/0")
    }

    @Test
    fun anotherAddressTypesCoinIsRefused() {
        assertRefused("BIP-44", sign(psbt(p2pkhSpend("m/44'/0'/0'/0/0"))), "m/44'/0'/0'/0/0")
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
    fun aMultisigCoinOfTheSameSeedIsRefused() {
        // Permafrost has no multisig wallets: a PSBT that needs a multisig input signed is refused
        val others = listOf(
            "legal winner thank year wave sausage worth useful legal winner thank yellow",
            "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong",
        ).map { DeterministicWallet.generate(MnemonicCode.toSeed(it.split(" "), "")).derivePrivateKey(KeyPath("m/48'/0'/0'/2'/0/0")).publicKey }
        val path = "m/48'/0'/0'/2'/0/0"
        val witnessScript = Script.createMultiSigMofN(2, (others + key(path)).sortedBy { it.value.toHex() })
        val prevTx = prevTx(Script.pay2wsh(witnessScript))
        val result = sign(psbt(prevTx to witnessInput(prevTx, claim(path), witnessScript = witnessScript)))
        assertRefused("multisig", result, path)
        // The message no longer sends the user to a multisig wallet
        assertFalse(refusals(result).single().message, refusals(result).single().message.contains("multisig"))
    }

    @Test
    fun aKeyDeclaredAtAPathThatDoesNotDeriveItIsNotSigned() {
        // Declared under account 0, where it doesn't derive; no sweep looks for it elsewhere
        val result = sign(psbt(p2wpkhSpend("m/84'/0'/1'/0/3", declared = "m/84'/0'/0'/0/3")))
        assertEquals(emptyList<Int>(), signedInputs(result))
        assertEquals(emptyList<InputSigningRefusal>(), refusals(result))
    }

    @Test
    fun theWalletsOwnKeyInAScriptItDoesNotMakeIsRefused() {
        val path = "m/84'/0'/0'/0/0"
        assertRefused("P2PKH", sign(psbt(p2pkhSpend(path))), path)

        val witnessScript = Script.createMultiSigMofN(1, listOf(key(path)))
        val prevTx = prevTx(Script.pay2wsh(witnessScript))
        assertRefused("P2WSH", sign(psbt(prevTx to witnessInput(prevTx, claim(path), witnessScript = witnessScript))), path)

        // The script a BIP-49 wallet would make for the same key
        val redeemScript = Script.pay2wpkh(key(path))
        val nestedPrevTx = prevTx(Script.pay2sh(redeemScript))
        val nested = sign(psbt(nestedPrevTx to witnessInput(nestedPrevTx, claim(path), redeemScript = redeemScript)))
        assertRefused("P2SH-P2WPKH", nested, path)
        assertTrue(refusals(nested).single() is InputSigningRefusal.NotWalletScript)
    }

    @Test
    fun aTaprootInputIsNeverSigned() {
        // Its Taproot (BIP-371) derivation is not read, so the input is none of the wallet's
        val asTaproot = sign(psbt(p2trSpend("m/86'/0'/0'/0/0")))
        assertEquals(emptyList<Int>(), signedInputs(asTaproot))
        assertEquals(emptyList<InputSigningRefusal>(), refusals(asTaproot))

        // Declared as one of the wallet's ordinary keys, the BIP-86 output of that key is refused as Taproot
        val asBip32 = psbt(p2trSpend("m/84'/0'/0'/0/0", asBip32 = true))
        val result = sign(asBip32)
        assertEquals(emptyList<Int>(), signedInputs(result))
        assertTrue("${refusals(result)}", refusals(result).single() is InputSigningRefusal.TaprootInput)
    }

    @Test
    fun anInputThatNamesTwoOfOurKeysIsSignedWithNeither() {
        // A 1-of-2 of this wallet's key and account 1's, declaring both, in either order
        val own = "m/84'/0'/0'/0/0"
        val other = "m/84'/0'/1'/0/0"
        val witnessScript = Script.createMultiSigMofN(1, listOf(key(own), key(other)).sortedBy { it.value.toHex() })
        val prevTx = prevTx(Script.pay2wsh(witnessScript))
        for (claims in listOf(claim(own) + claim(other), claim(other) + claim(own))) {
            val result = sign(psbt(prevTx to witnessInput(prevTx, claims, witnessScript = witnessScript)))
            assertEquals("$claims", emptyList<Int>(), signedInputs(result))
            assertEquals("$claims", 1, refusals(result).size)
        }
    }

    @Test
    fun theWalletsOwnCoinDeclaredWithAForeignEntryFirstIsSignedWithItsOwnKeyOnly() {
        // The first entry is account 1's key, which the scope refuses; the second is the wallet's
        // own, which the script pays, and it signs
        val own = "m/84'/0'/0'/0/0"
        val prevTx = prevTx(Script.pay2wpkh(key(own)))
        val result = sign(psbt(prevTx to witnessInput(prevTx, claim("m/84'/0'/1'/0/0") + claim(own))))
        assertEquals("$result", listOf(0), signedInputs(result))
        assertEquals(setOf(key(own)), (result as Either.Right).value.psbt.inputs[0].partialSigs.keys)
        assertEquals(emptyList<InputSigningRefusal>(), refusals(result))
    }

    @Test
    fun theFirstWalletBranchKeyListedIsTriedEvenWhenTheScriptDoesNotPayIt() {
        // The coin pays the wallet's key at /0/0. Listed first, a second wallet-branch key (/0/1)
        // that no script of the input references passes the scope (SingleSigSigningScope's
        // foreignScriptRefusal returns null for it), so it is picked and vaultovich refuses the
        // input. Listed second, the coin's own key is picked and the input signs.
        val own = "m/84'/0'/0'/0/0"
        val other = "m/84'/0'/0'/0/1"
        val prevTx = prevTx(Script.pay2wpkh(key(own)))

        val otherFirst = sign(psbt(prevTx to witnessInput(prevTx, claim(other) + claim(own))))
        assertEquals("$otherFirst", emptyList<Int>(), signedInputs(otherFirst))
        assertEquals(listOf(InputSigningRefusal.KeyMismatch(0)), refusals(otherFirst))

        val ownFirst = sign(psbt(prevTx to witnessInput(prevTx, claim(own) + claim(other))))
        assertEquals("$ownFirst", listOf(0), signedInputs(ownFirst))
        assertEquals(setOf(key(own)), (ownFirst as Either.Right).value.psbt.inputs[0].partialSigs.keys)
    }

    @Test
    fun ourKeyDeclaredOnSomeoneElsesScriptIsStillAKeyMismatch() {
        // The script does not contain our key at all: the signer's own refusal says so
        val prevTx = prevTx(Script.pay2wpkh(payee))
        val result = sign(psbt(prevTx to witnessInput(prevTx, claim("m/84'/0'/0'/0/0"))))

        assertEquals(emptyList<Int>(), signedInputs(result))
        assertTrue("${refusals(result)}", refusals(result).single() is InputSigningRefusal.KeyMismatch)
    }

    @Test
    fun theWalletsOwnInputsAreStillSignedBesideARefusedOne() {
        val result = sign(psbt(p2wpkhSpend("m/84'/0'/0'/1/7", salt = 1), p2wpkhSpend("m/84'/0'/1'/0/0", salt = 2)))

        assertEquals("$result", listOf(0), signedInputs(result))
        val refusal = refusals(result).single()
        assertEquals(1, refusal.inputIndex)
        assertTrue(refusal.message, refusal.message.contains("m/84'/0'/1'/0/0"))
    }

    @Test
    fun manyInputsOfAnotherAccountAreDescribedInOneParagraph() {
        val result = sign(psbt(
            p2wpkhSpend("m/84'/0'/1'/0/0", salt = 1),
            p2wpkhSpend("m/84'/0'/1'/0/1", salt = 2),
            p2wpkhSpend("m/84'/0'/1'/1/5", salt = 3),
        ))
        assertEquals(3, refusals(result).size)
        val text = InputSigningRefusal.describe(refusals(result))
        assertTrue(text, text.startsWith("Inputs #0 to #2: These inputs need keys"))
        assertTrue(text, text.contains("m/84'/0'/1'/0/0"))
        assertFalse(text, text.contains("\n"))
    }

    @Test
    fun theWalletStillSignsItsOwnCoins() {
        assertEquals(listOf(0), signedInputs(sign(psbt(p2wpkhSpend("m/84'/0'/0'/0/0")))))
        assertEquals(listOf(0), signedInputs(sign(psbt(p2wpkhSpend("m/84'/0'/0'/1/7")))))
    }

    @Test
    fun noWalletOfAnotherAccountTypeHasASigningScope() {
        // Permafrost has only BIP-84 accounts: BIP-44, BIP-49, BIP-86 and BIP-352 are refused
        // before anything is signed, rather than read as native segwit
        for (accountPath in listOf("m/44'/0'/0'", "m/49'/0'/0'", "m/86'/0'/0'", "m/352'/0'/0'", "m/84'/2'/0'")) {
            assertThrows(accountPath, IllegalArgumentException::class.java) { WalletSigningService.singleSigScope(accountPath) }
            assertThrows(accountPath, IllegalArgumentException::class.java) { DerivationPaths.getScriptType(accountPath) }
        }
    }

    @Test
    fun aTestnetWalletSignsItsOwnAccountOnly() {
        val account = "m/84'/1'/0'"
        assertEquals(listOf(0), signedInputs(sign(psbt(p2wpkhSpend("$account/0/0")), account)))
        assertRefused("testnet account 1", sign(psbt(p2wpkhSpend("m/84'/1'/1'/0/0")), account), "m/84'/1'/1'/0/0")
    }

    @Test
    fun theWalletsOwnCoinIsSignedOnlyWhenItsDerivationNamesItsKey() {
        // A coordinator that rewrote the account: the declared path doesn't derive the key, and no
        // sweep of other accounts finds it, so nothing is signed
        val swept = sign(psbt(p2wpkhSpend("m/84'/0'/0'/0/3", declared = "m/84'/0'/5'/0/3")))
        assertEquals(emptyList<Int>(), signedInputs(swept))
        assertEquals(emptyList<InputSigningRefusal>(), refusals(swept))

        // No derivation entry: no search of the wallet's addresses finds it either
        val lookedUp = sign(psbt(p2wpkhSpend("m/84'/0'/0'/1/2", declared = null)))
        assertEquals(emptyList<Int>(), signedInputs(lookedUp))
        assertEquals(emptyList<InputSigningRefusal>(), refusals(lookedUp))
    }
}
