package io.github.yojen7.permafrost.signer

import io.github.yojen7.permafrost.domain.service.util.WalletConstants
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure

/**
 * Details extracted from a PSBT for display purposes.
 */
data class PsbtDetails(
    val inputs: List<PsbtInput>,
    val outputs: List<PsbtOutput>,
    val fee: Long?,  // From the inputs' declared amounts; null when an input declares none
    // False when a signature could be spent with a different fee (see FeeVerification): several
    // inputs, not all taproot, one without its previous transaction. [fee] is then only declared.
    val feeVerified: Boolean,
    // False when the outputs, or the inputs' declared amounts, add up to more than 21 million BTC
    // (see TransactionValidity.moneyTotal): the transaction can never be valid, and [fee] is null.
    val amountsInRange: Boolean = true,
    // Transaction size in virtual bytes (vBytes); null when an input isn't native segwit and so
    // can't be sized (PsbtSizeCalculator), in which case signing is refused, not guessed
    val virtualSize: Int?,
    // The transaction's nLockTime: 0 for none, a block height below 500,000,000, else a Unix time.
    // The review shows it when it isn't 0: the transaction can't be mined before it
    val lockTime: Long = 0
)

/**
 * PSBT input details.
 */
data class PsbtInput(
    val address: String,
    val prevTxHash: String,
    val prevTxIndex: Int,
    val value: Long
)

/**
 * PSBT output details.
 *
 * @property address the on-chain address shown to the user
 */
data class PsbtOutput(
    val address: String,
    val value: Long
)

/**
 * Whether a PSBT output pays the active wallet, established by deriving its script ourselves
 * rather than by trusting the PSBT's derivation hints.
 */
sealed interface PsbtOutputOwnership {
    /** Pays this wallet's address [index] on its change branch when [isChange], else its receive branch. */
    data class Ours(val isChange: Boolean, val index: Long) : PsbtOutputOwnership

    /** Pays someone else. */
    data object External : PsbtOutputOwnership

    /**
     * The PSBT claims this output pays the wallet, but its script does not derive from the wallet's
     * keys. This is how an attacker's address passed off as change looks, so the output is shown as
     * a payment with a warning and never folded into change, and the PSBT is refused
     * ([OutputSigningRefusal.ClaimMismatch]).
     */
    data object ClaimMismatch : PsbtOutputOwnership

    /**
     * Provably pays this wallet's address [index] on its change branch when [isChange], else its
     * receive branch, but at an index too deep for any wallet to scan (see `AddressIndexBound`), so
     * the user's wallets would not find the coins. Shown as a payment with a warning that says so,
     * never folded into change, and the PSBT is refused ([OutputSigningRefusal.UntrackedIndex]).
     */
    data class UntrackedIndex(val isChange: Boolean, val index: Long) : PsbtOutputOwnership
}

/** A PSBT signed by this wallet: every input carries this wallet's signature. */
data class SigningResult(val signedPsbt: String)

/**
 * Why Permafrost won't sign a PSBT. Nothing of it is signed: Permafrost signs a transaction only
 * when every input is a coin of the open wallet, and then signs every input.
 *
 * @property message what the review shows, worded for the user
 * @property inputs the inputs that stop it, when the reason is theirs; empty for a reason that
 *   belongs to the whole transaction, such as silent-payment fields or the other network
 * @property outputs the outputs that stop it, when the reason is theirs
 */
data class SigningRefusal(
    val message: String,
    val inputs: List<InputSigningRefusal> = emptyList(),
    val outputs: List<OutputSigningRefusal> = emptyList(),
) {
    companion object {
        /** The refusal for [inputs], described as [InputSigningRefusal.describe] does. */
        fun of(inputs: List<InputSigningRefusal>): SigningRefusal =
            SigningRefusal(InputSigningRefusal.describe(inputs), inputs)

        /** The refusal for [outputs], described as [OutputSigningRefusal.describe] does. */
        fun ofOutputs(outputs: List<OutputSigningRefusal>): SigningRefusal =
            SigningRefusal(OutputSigningRefusal.describe(outputs), outputs = outputs)
    }
}

/**
 * Why Sign is off when the wallet couldn't be asked about a PSBT that reads well: its keys were
 * wiped as the session ended, between reading the PSBT and checking it, say. The PSBT is not at
 * fault, and nothing is signed.
 */
const val WALLET_CHECK_FAILED =
    "This transaction couldn't be checked against the wallet, so it can't be signed. Open the " +
        "wallet again and scan it once more."

/**
 * "Input #2", "Inputs #0 and #3", or "Inputs #0 to #3" for a run of three or more, for the [noun]
 * "Input" or "Output".
 */
private fun numberedLabel(noun: String, indices: List<Int>): String {
    val contiguous = indices.size >= 3 && indices.zipWithNext().all { (a, b) -> b == a + 1 }
    return when {
        indices.size == 1 -> "$noun #${indices[0]}"
        contiguous -> "${noun}s #${indices.first()} to #${indices.last()}"
        else -> "${noun}s " + indices.dropLast(1).joinToString(", ") { "#$it" } + " and #${indices.last()}"
    }
}

/** Why an output at or past the address index bound is refused: the bound, and what it means for the coins. */
private val BEYOND_THE_BOUND =
    "Permafrost shows and checks only the first ${WalletConstants.SINGLE_SIG_ADDRESS_GAP} addresses of each " +
        "branch (#0 to #${WalletConstants.SINGLE_SIG_ADDRESS_GAP - 1}), and your wallets may never look this " +
        "far for these coins, so it refused."

/** What every refusal of an output that is not an address ends with: what Permafrost does pay. */
private const val ONLY_FIVE_ADDRESS_TYPES =
    "Permafrost pays only the five standard address types (P2PKH, P2SH, P2WPKH, P2WSH and P2TR), so it refused."

/**
 * Why Permafrost won't sign a transaction because of one of its outputs:
 * - an output that is not one of the five address types (`OutputAddressRule`): its coins could be
 *   taken by anyone, or lost. The review shows no address for such an output;
 * - an output the PSBT passes off as this wallet's, or one that pays this wallet where no wallet
 *   will look, decided as the review decides it (`PsbtOutputClassifier`), so the review's flag on
 *   an output and the refusal always agree.
 *
 * Like [InputSigningRefusal]: an index-free [detail], [message] for one output, and [describe] for
 * a list, one paragraph per distinct reason naming every output it applies to.
 */
sealed class OutputSigningRefusal {
    abstract val outputIndex: Int

    /** Plain-language explanation of the reason alone, with no reference to which output. */
    abstract val detail: String

    /** Plain-language explanation for this one output, shown to the user verbatim. */
    val message: String get() = "Output #$outputIndex: $detail"

    /** What [describe] groups by. */
    internal open val groupKey: String get() = detail

    /** The paragraph for [count] outputs that share this [groupKey], with this one as the example. */
    internal open fun groupDetail(count: Int): String = detail

    /**
     * A derivation entry of the output names a key of this wallet's seed, but the output doesn't pay
     * this wallet: not that key on the wallet's own branches, nor any address the gap scan finds.
     * This is how an attacker's address passed off as change looks.
     */
    data class ClaimMismatch(override val outputIndex: Int) : OutputSigningRefusal() {
        override val detail: String
            get() = "The PSBT marks this output as this wallet's, but it doesn't pay this wallet. " +
                "Permafrost won't sign a transaction that passes off another address as the wallet's own."

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "The PSBT marks these outputs as this wallet's, but they don't pay this wallet. " +
                "Permafrost won't sign a transaction that passes off other addresses as the wallet's own."
    }

    /**
     * The output pays this wallet's address [index] on its change branch when [isChange], else its
     * receive branch, at or past `AddressIndexBound`: further than the app shows or scans, and further
     * than a wallet may look, so the coins could be lost or held to ransom.
     */
    data class UntrackedIndex(
        override val outputIndex: Int,
        val isChange: Boolean,
        val index: Long,
    ) : OutputSigningRefusal() {
        private val address: String get() = "${if (isChange) "change" else "receive"} address #$index"

        override val detail: String
            get() = "This output pays this wallet's $address. $BEYOND_THE_BOUND"

        override val groupKey: String get() = "untracked"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs pay this wallet at addresses such as $address. $BEYOND_THE_BOUND"
    }

    /**
     * A version 1 witness program that is not 32 bytes long: it has a Taproot output's version, and
     * its bech32m encoding starts `bc1p` like a Taproot address, but only a 32-byte program is
     * Taproot (BIP-341). No rule protects any other length, so anyone can spend it; miners have.
     *
     * @property programSize the program's length in bytes, 2 to 40 and not 32
     */
    data class TaprootWrongLength(
        override val outputIndex: Int,
        val programSize: Int,
    ) : OutputSigningRefusal() {
        override val detail: String
            get() = "This output is not a Taproot address, though it starts like one: it holds " +
                "$programSize bytes where a Taproot address holds exactly 32. Anyone can take coins " +
                "sent to it. $ONLY_FIVE_ADDRESS_TYPES"

        override val groupKey: String get() = "taproot length"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs are not Taproot addresses, though they start like one: they don't hold " +
                "exactly 32 bytes, as a Taproot address does. Anyone can take coins sent to them. " +
                ONLY_FIVE_ADDRESS_TYPES
    }

    /**
     * A witness program of [version] 2 to 16, whatever its length: no soft fork has given these
     * versions rules, so anyone can spend it.
     */
    data class FutureSegwitVersion(
        override val outputIndex: Int,
        val version: Int,
    ) : OutputSigningRefusal() {
        override val detail: String
            get() = "This output pays a segwit version $version address, a kind Bitcoin has no rules " +
                "for yet. Until it has, anyone can take coins sent to it. $ONLY_FIVE_ADDRESS_TYPES"

        override val groupKey: String get() = "future segwit version"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs pay segwit addresses of versions Bitcoin has no rules for yet, such as " +
                "version $version. Until it has, anyone can take coins sent to them. $ONLY_FIVE_ADDRESS_TYPES"
    }

    /**
     * A version 0 witness program that is not 20 or 32 bytes long: BIP-141 makes it unspendable.
     *
     * @property programSize the program's length in bytes
     */
    data class SegwitWrongLength(
        override val outputIndex: Int,
        val programSize: Int,
    ) : OutputSigningRefusal() {
        override val detail: String
            get() = "This output looks like a native segwit address but is not one: it holds " +
                "$programSize bytes where such an address holds 20 or 32. No one can ever spend " +
                "coins sent to it, so they would be lost. $ONLY_FIVE_ADDRESS_TYPES"

        override val groupKey: String get() = "segwit length"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs look like native segwit addresses but are not: they don't hold 20 or 32 " +
                "bytes, as such an address does. No one can ever spend coins sent to them, so they " +
                "would be lost. $ONLY_FIVE_ADDRESS_TYPES"
    }

    /**
     * A script with the shape of an address's script but other bytes: a standard template written
     * with a longer push than it needs. The address it resembles is not where its coins go.
     */
    data class AddressLookalike(override val outputIndex: Int) : OutputSigningRefusal() {
        override val detail: String
            get() = "This output pays a script that looks like an address but is not one, so its " +
                "coins would not go to that address: anyone could take them, or they could be lost. " +
                ONLY_FIVE_ADDRESS_TYPES

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs pay scripts that look like addresses but are not, so their coins would " +
                "not go to those addresses: anyone could take them, or they could be lost. " +
                ONLY_FIVE_ADDRESS_TYPES
    }

    /** A data output: a script that starts with `OP_RETURN`, which nothing can spend, whatever its amount. */
    data class DataOutput(override val outputIndex: Int) : OutputSigningRefusal() {
        override val detail: String
            get() = "This output carries data (OP_RETURN) and pays no address. Any coins sent to it " +
                "are lost. $ONLY_FIVE_ADDRESS_TYPES"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs carry data (OP_RETURN) and pay no address. Any coins sent to them are " +
                "lost. $ONLY_FIVE_ADDRESS_TYPES"
    }

    /** Any other script with no address: a bare script, such as bare multisig, a bare public key or `OP_TRUE`. */
    data class NoAddress(override val outputIndex: Int) : OutputSigningRefusal() {
        override val detail: String
            get() = "This output pays a bare script, not an address. Its coins could be taken by " +
                "anyone, or lost. $ONLY_FIVE_ADDRESS_TYPES"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs pay bare scripts, not addresses. Their coins could be taken by anyone, " +
                "or lost. $ONLY_FIVE_ADDRESS_TYPES"
    }

    companion object {
        /** One paragraph per distinct reason, each naming every output it applies to, in first-seen order. */
        fun describe(refusals: List<OutputSigningRefusal>): String =
            refusals.groupBy { it.groupKey }.values.joinToString("\n\n") { group ->
                "${numberedLabel("Output", group.map { it.outputIndex })}: ${group.first().groupDetail(group.size)}"
            }
    }
}

/**
 * Why Permafrost won't sign one input, and so the PSBT it is in.
 *
 * Each refusal carries an index-free [detail]; [message] prefixes it with the one input, and
 * [describe] folds a whole list into one paragraph per distinct reason naming every input it
 * applies to, so a four-input transaction refused for one reason reads as one paragraph, not four.
 */
sealed class InputSigningRefusal {
    abstract val inputIndex: Int

    /** Plain-language explanation of the reason alone, with no reference to which input. */
    abstract val detail: String

    /** Plain-language explanation for this one input, shown to the user verbatim. */
    val message: String get() = "Input #$inputIndex: $detail"

    /**
     * What [describe] groups by: the [detail], unless that names this input's own key, so that
     * inputs refused for the same reason share one paragraph whatever their keys.
     */
    internal open val groupKey: String get() = detail

    /** The paragraph for [count] inputs that share this [groupKey], with this one as the example. */
    internal open fun groupDetail(count: Int): String = detail

    /** The input names no key of this wallet's seed: it is someone else's coin. */
    data class NotThisWallet(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "This coin isn't this wallet's: the input names no key of this wallet's seed. " +
                "Permafrost signs a transaction only when every input is a coin of this wallet."
    }

    /**
     * The input names more than one key of this wallet's seed. A coin of this wallet is paid to
     * exactly one of its keys, so Permafrost doesn't pick one.
     */
    data class SeveralKeys(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "This input names more than one key of this wallet's seed. A coin of this " +
                "wallet is paid to exactly one of its keys, so Permafrost refused."
    }

    /**
     * The input names a key of this wallet at [keyPath], but its coin isn't paid to that key: the
     * seed has another key at that path, or the coin's script pays another key.
     */
    data class KeyMismatch(
        override val inputIndex: Int,
        val keyPath: String,
    ) : InputSigningRefusal() {
        override val detail: String
            get() = "This input names the key at $keyPath, but its coin isn't paid to this wallet's " +
                "key at that path. Permafrost signs only coins of this wallet's own addresses, so it " +
                "refused."

        override val groupKey: String get() = "key mismatch"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These inputs name keys of this wallet, such as the key at $keyPath, but their coins " +
                "aren't paid to those keys. Permafrost signs only coins of this wallet's own " +
                "addresses, so it refused."
    }

    /**
     * The input needs a key of this wallet's seed that is not on the open wallet's own receive or
     * change branches: another account, another address type, another wallet of the same seed, or
     * the master key itself.
     *
     * @property keyPath the key's path below the master key, as the PSBT declares it
     * @property accountPath the open wallet's account path, whose `/0/…` and `/1/…` keys it signs with
     */
    data class OutsideWallet(
        override val inputIndex: Int,
        val keyPath: String,
        val accountPath: String,
    ) : InputSigningRefusal() {
        private val key: String get() = if (keyPath == "m") "the master key (m)" else "the key at $keyPath"
        private val ownKeys: String get() = "this wallet's own keys ($accountPath/0/… and $accountPath/1/…)"

        override val detail: String
            get() = "This input needs $key. That key comes from this wallet's seed but is not one of " +
                "$ownKeys, so Permafrost refused to sign it. If the coin is yours, switch this wallet " +
                "to the account that holds this key, and sign there."

        override val groupKey: String get() = "outside $accountPath"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These inputs need keys that come from this wallet's seed but are not $ownKeys, such as " +
                "$key, so Permafrost refused to sign them. If the coins are yours, switch this wallet " +
                "to the account that holds those keys, and sign there."
    }

    /**
     * The input is already finalized: it carries a finished scriptSig or witness, made elsewhere.
     * Permafrost signs every input of a transaction it signs, and it can't sign this one.
     */
    data class AlreadyFinalized(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "This input is already finalized: it carries a finished signature made elsewhere. " +
                "Permafrost signs a transaction only when it signs every input itself."
    }

    /**
     * The input carries a Taproot field (BIP-371: a key-path or script-path signature, a leaf
     * script, a Taproot key derivation, an internal key or a Merkle root). Permafrost signs native
     * segwit (P2WPKH) coins only, and a coordinator writes none of these on one, so the PSBT is
     * malformed or was made to mislead.
     */
    data class TaprootFields(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "This input carries Taproot data. Permafrost signs only native segwit (P2WPKH) " +
                "coins, which never have any, so this PSBT is malformed or has been tampered with, " +
                "and Permafrost refused."

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These inputs carry Taproot data. Permafrost signs only native segwit (P2WPKH) coins, " +
                "which never have any, so this PSBT is malformed or has been tampered with, and " +
                "Permafrost refused."
    }

    /**
     * A transaction of several inputs, where this input lacks its previous transaction. Without
     * it the input's amount, and so the fee shown on screen, cannot be verified (the BIP-143 fee
     * attack, CVE-2020-14199; see `FeeVerification`).
     */
    data class MissingPreviousTransaction(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "Previous transaction missing, so the fee cannot be verified. Re-export the PSBT " +
                "with non-witness UTXOs included."
    }

    /**
     * The input asks for a sighash type other than SIGHASH_ALL: one that lets the transaction be
     * changed after it is signed, or one not defined for this input at all.
     */
    data class SighashNotAllowed(
        override val inputIndex: Int,
        val sighashType: Int,
    ) : InputSigningRefusal() {
        override val detail: String
            // Rendered unsigned: PSBT_IN_SIGHASH_TYPE is parsed as a signed Int, so the offending
            // value is often negative and "0x-1" would tell the user nothing.
            get() = "Sighash type 0x${sighashType.toUInt().toString(16)} was requested. Permafrost " +
                "only signs with SIGHASH_ALL, which commits to the whole transaction, so it refused."
    }

    /**
     * The signature made for this input failed the check every signature gets before any is
     * released (`PsbtSigner.signatureVerifies`). The fault is in the device or the app, not in the
     * transaction; nothing was released.
     */
    data class SignatureNotVerified(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "The signature made for this input didn't verify, so nothing was signed. That " +
                "is a fault in this device or in Permafrost, not in the transaction: don't sign " +
                "with this device until the cause is known."

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "The signatures made for these inputs didn't verify, so nothing was signed. That is a " +
                "fault in this device or in Permafrost, not in the transaction: don't sign with " +
                "this device until the cause is known."
    }

    data class Other(
        override val inputIndex: Int,
        val reason: String,
    ) : InputSigningRefusal() {
        override val detail: String get() = "Could not be signed: $reason"
    }

    companion object {
        /**
         * One paragraph per distinct reason, each naming every input it applies to, in first-seen
         * order: "Inputs #0 to #3: Previous transaction missing, …". A reason that names a key
         * gives the first input's key as the example.
         */
        fun describe(refusals: List<InputSigningRefusal>): String =
            refusals.groupBy { it.groupKey }.values.joinToString("\n\n") { group ->
                "${numberedLabel("Input", group.map { it.inputIndex })}: ${group.first().groupDetail(group.size)}"
            }

        /**
         * Maps bitcoin-kmp's [UpdateFailure] onto a user-facing refusal. The signing gate
         * (`SigningGate`) and the signing policy (`SignPolicy`) refuse every input bitcoin-kmp
         * would, so this is the fallback for an input they let through and it still declined.
         */
        fun from(inputIndex: Int, failure: UpdateFailure): InputSigningRefusal = when (failure) {
            is UpdateFailure.CannotSignInput -> Other(inputIndex, failure.reason)
            is UpdateFailure.InvalidWitnessUtxo -> Other(inputIndex, failure.reason)
            is UpdateFailure.InvalidNonWitnessUtxo -> Other(inputIndex, failure.reason)
            is UpdateFailure.InvalidInput -> Other(inputIndex, failure.reason)
            else -> Other(inputIndex, failure.toString())
        }
    }
}
