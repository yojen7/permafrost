package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.data.model.SigningRefusal
import io.github.yojen7.permafrost.domain.bitcoin.carried.SingleSigAccount
import io.github.yojen7.permafrost.domain.service.bitcoin.WalletSigningService
import io.github.yojen7.permafrost.domain.service.psbt.PsbtAnalyzer
import io.github.yojen7.permafrost.domain.service.psbt.PsbtOutputClassifier
import io.github.yojen7.permafrost.domain.service.psbt.PsbtSigner
import io.github.yojen7.permafrost.domain.service.psbt.SigningGate
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.ScriptElt
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import java.util.Base64

/**
 * KAT kat-06 ([KatKit]: the test mnemonic on testnet, one input with its previous transaction, a
 * payment of 70,000 sat, change of 29,859 sat at m/84'/1'/0'/1/0 and a fee of 141 sat at 141 vB),
 * and copies of it whose change output (output #1) a coordinator has written otherwise. Public test
 * data only: never use these keys for real funds.
 */
internal object Kat06 {

    val master: DeterministicWallet.ExtendedPrivateKey = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(KatKit.wallet("K1").mnemonic.split(" "), "")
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

    /**
     * The review's rows for [psbt], as the view model builds them: `Wallet.classifyPsbtOutputs`'s
     * classification ([PsbtOutputClassifier.classify]), from the master key and signing scope the
     * gate is given ([gate]).
     */
    fun review(psbt: Psbt): List<OutputWithType> {
        val details = PsbtAnalyzer.getPsbtDetails(psbt, isTestnet = true)!!
        val ownership = PsbtOutputClassifier.classify(psbt, master, scope)
        return details.outputs.zip(ownership) { output, owner -> OutputWithType.of(output, owner) }
    }
}
