package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.data.model.PsbtOutputOwnership
import com.gorunjinian.metrovault.data.model.SigningRefusal
import com.gorunjinian.metrovault.domain.bitcoin.carried.ScriptType
import com.gorunjinian.metrovault.domain.bitcoin.carried.SingleSigAccount
import com.gorunjinian.metrovault.domain.bitcoin.carried.verifyOutput
import com.gorunjinian.metrovault.domain.service.bitcoin.AddressService
import com.gorunjinian.metrovault.domain.service.bitcoin.WalletSigningService
import com.gorunjinian.metrovault.domain.service.psbt.PsbtAnalyzer
import com.gorunjinian.metrovault.domain.service.psbt.PsbtOutputClassifier
import com.gorunjinian.metrovault.domain.service.psbt.PsbtSigner
import com.gorunjinian.metrovault.domain.service.psbt.SigningGate
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils
import com.gorunjinian.metrovault.feature.transaction.components.OutputWithType
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.MnemonicCode
import fr.acinq.bitcoin.PublicKey
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.ScriptElt
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.KeyPathWithMaster
import fr.acinq.bitcoin.psbt.Output
import fr.acinq.bitcoin.psbt.Psbt
import fr.acinq.bitcoin.utils.Either
import java.util.Base64

/**
 * KAT kat-06 ([KatKit]: the test mnemonic on testnet, one input with its previous transaction, a
 * payment of 70,000 sat, change of 29,859 sat at m/84'/1'/0'/1/0 and a fee of 141 sat at 141 vB),
 * and copies of it whose change output (output #1) a coordinator has written otherwise. Public test
 * data only: never use these keys for real funds.
 */
internal object Kat06 {

    val master: DeterministicWallet.ExtendedPrivateKey = DeterministicWallet.generate(
        MnemonicCode.toSeed(KatKit.wallet("K1").mnemonic.split(" "), "")
    )
    val fingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey)
    private const val ACCOUNT_PATH = "m/84'/1'/0'"
    val accountPath = KeyPath(ACCOUNT_PATH)
    val accountKey: DeterministicWallet.ExtendedPublicKey = master.derivePrivateKey(accountPath).extendedPublicKey
    val account = SingleSigAccount(fingerprint, accountPath, accountKey)
    val scope get() = WalletSigningService.singleSigScope(ACCOUNT_PATH)

    val psbt: Psbt = read(KatKit.case("kat-06").unsignedPsbt)

    /** Someone else's key: not of this seed. */
    val stranger: PublicKey = DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey

    fun read(base64: String): Psbt = (Psbt.read(Base64.getDecoder().decode(base64)) as Either.Right).value

    fun write(psbt: Psbt): String = Base64.getEncoder().encodeToString(Psbt.write(psbt).toByteArray())

    /** This wallet's key at address [index] of [branch] (0 receive, 1 change). */
    fun key(branch: Long, index: Long): PublicKey = accountKey.derivePublicKey(listOf(branch, index)).publicKey

    /** A derivation entry naming this seed's key [key] at `m/84'/1'/0'/branch/index`. */
    fun claim(key: PublicKey, branch: Long, index: Long): Map<PublicKey, KeyPathWithMaster> =
        mapOf(key to KeyPathWithMaster(fingerprint, accountPath.append(listOf(branch, index))))

    /**
     * [base] (kat-06) with output [index] paying [script] instead, declared with [claims] (none: no
     * entry), and its amount [amount] when given. The input, and so its amount, stays as it is.
     */
    fun withOutput(
        index: Int,
        script: List<ScriptElt>,
        claims: Map<PublicKey, KeyPathWithMaster>,
        amount: Satoshi? = null,
        base: Psbt = psbt,
    ): Psbt {
        val tx = base.global.tx
        val txOut = tx.txOut.toMutableList()
        txOut[index] = TxOut(amount ?: txOut[index].amount, script)
        val outputs = base.outputs.toMutableList()
        outputs[index] = Output.WitnessOutput(null, null, claims, null, emptyMap(), emptyList())
        return Psbt(base.global.copy(tx = tx.copy(txOut = txOut)), base.inputs, outputs)
    }

    /** kat-06 with its change paying this wallet's address [index] of [branch], declared truthfully or ([declared] false) not at all. */
    fun changeAt(branch: Long, index: Long, declared: Boolean = true): Psbt {
        val key = key(branch, index)
        return withOutput(1, Script.pay2wpkh(key), if (declared) claim(key, branch, index) else emptyMap())
    }

    /** kat-06 whose change entry still names this wallet's change key 1/0, but whose change pays [stranger]. */
    fun falseChangeClaim(): Psbt = withOutput(1, Script.pay2wpkh(stranger), claim(key(1, 0), 1, 0))

    /** The signing gate, as the review asks it for the testnet wallet of the test mnemonic. */
    fun gate(psbt: Psbt): SigningRefusal? = SigningGate.check(psbt, master, true, scope).left

    /** What the signer does with [psbt] for that wallet. */
    fun sign(psbt: Psbt): Either<SigningRefusal, Psbt> = PsbtSigner.signParsedPsbt(psbt, master, isTestnet = true, scope = scope)

    /** The review's rows for [psbt], as `Wallet.classifyPsbtOutputs` and the view model work them out. */
    fun review(psbt: Psbt): List<OutputWithType> {
        val details = PsbtAnalyzer.getPsbtDetails(psbt, isTestnet = true)!!
        val ownership: List<PsbtOutputOwnership> = PsbtOutputClassifier.classify(
            details.outputs.map { it.address },
            { index -> psbt.verifyOutput(index, account) },
            { address -> AddressService().checkAddressBelongsToWallet(address, accountKey, ScriptType.P2WPKH, isTestnet = true) }
        )
        return details.outputs.zip(ownership) { output, owner -> OutputWithType.of(output, owner) }
    }
}
