package io.github.yojen7.permafrost.signer

import io.github.yojen7.permafrost.btc.Block
import io.github.yojen7.permafrost.btc.BlockHash
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.signer.internal.addressPath
import java.util.Locale

data class PsbtDetails(
    val inputs: List<PsbtInput>,
    val outputs: List<PsbtOutput>,
    val fee: Long?,  // From the inputs' declared amounts; null when an input declares none
    // False when a signature could be spent with a different fee (see FeeVerification): several
    // inputs, not all taproot, one without its previous transaction. [fee] is then only declared.
    val feeVerified: Boolean,
    // False when the outputs, or the inputs' declared amounts, add up to more than 21 million BTC
    // (see [moneyTotal]): the transaction can never be valid, and [fee] is null.
    val amountsInRange: Boolean = true,
    // In vBytes; null when an input isn't native segwit and so can't be sized (PsbtSizeCalculator),
    // in which case signing is refused, not guessed
    val virtualSize: Int?,
    // nLockTime: 0 for none, a block height below 500,000,000, else a Unix time. The review shows it
    // when it isn't 0: binding only when at least one input's sequence is not final
    val lockTime: Long = 0,
    val version: Long = 2,
)

data class PsbtInput(
    val address: String,
    val prevTxHash: String,
    val prevTxIndex: Long,
    val value: Long?,  // In sats; null when the input declares no amount
    val sequence: Long = 0xfffffffdL,
)

data class PsbtOutput(
    val address: String,
    val value: Long
)

/** Whether an output pays the active wallet, by deriving its script ourselves, not by trusting the PSBT. */
sealed interface PsbtOutputOwnership {
    data class Ours(val isChange: Boolean, val index: Long) : PsbtOutputOwnership

    data object External : PsbtOutputOwnership

    /**
     * The PSBT claims this output pays the wallet, but its script doesn't derive from the wallet's
     * keys: an attacker's address passed off as change. Shown as a payment with a warning, never
     * folded into change, and the PSBT is refused.
     */
    data object ClaimMismatch : PsbtOutputOwnership

    /**
     * Provably pays this wallet, but at an index too deep for any wallet to scan (`AddressIndexBound`),
     * so the coins would not be found. Shown as a payment with a warning, never folded into change,
     * and the PSBT is refused.
     */
    data class UntrackedIndex(val isChange: Boolean, val index: Long) : PsbtOutputOwnership
}

/**
 * Why Permafrost won't sign a PSBT; nothing of it is signed. [inputs] and [outputs] name the ones that
 * stop it, and are empty for a reason of the whole transaction (silent payments, the other network,
 * a transaction that can never be valid). [otherAccount] is the account that every coin belongs to, when
 * that is all that is wrong so far.
 */
data class SigningRefusal(
    val message: String,
    val inputs: List<InputSigningRefusal> = emptyList(),
    val outputs: List<OutputSigningRefusal> = emptyList(),
    val otherAccount: Long? = null,
) {
    companion object {
        fun of(inputs: List<InputSigningRefusal>): SigningRefusal =
            SigningRefusal(InputSigningRefusal.describe(inputs), inputs)

        /** [of] the coins not this account's, of a transaction's [inputCount]; all of one other account's say which. */
        internal fun ofCoins(inputs: List<InputSigningRefusal>, inputCount: Int): SigningRefusal {
            val account = inputs.map { (it as? InputSigningRefusal.OutsideWallet)?.otherAccount }.toSet().singleOrNull()
            if (account == null || inputs.size != inputCount) return of(inputs)
            val coins = if (inputCount == 1) "This coin belongs" else "These coins belong"
            val next = if (account <= MAX_ACCOUNT_NUMBER) "Switch to account $account, then scan again."
            else "Permafrost opens only accounts 0 to $MAX_ACCOUNT_NUMBER, so it can't sign this transaction."
            return SigningRefusal("$coins to account $account. $next", inputs, otherAccount = account)
        }

        fun ofOutputs(outputs: List<OutputSigningRefusal>): SigningRefusal =
            SigningRefusal(OutputSigningRefusal.describe(outputs), outputs = outputs)
    }
}

/** The account numbers a wallet takes: 0 to this. */
const val MAX_ACCOUNT_NUMBER = 99

const val WALLET_CHECK_FAILED =
    "The wallet isn't loaded, so this transaction couldn't be checked and can't be signed. Open " +
        "the wallet again and scan it once more."

/** A message-signing request (BIP-322), whether the scan or the signing gate finds it. */
const val MESSAGE_SIGNING_REFUSAL =
    "This is a message-signing request (BIP-322), not a transaction. Permafrost doesn't sign messages."

/** "Input #2", "Inputs #0 and #3", or "Inputs #0 to #3" for a run of three or more. */
private fun numberedLabel(noun: String, indices: List<Int>): String {
    val contiguous = indices.size >= 3 && indices.zipWithNext().all { (a, b) -> b == a + 1 }
    return when {
        indices.size == 1 -> "$noun #${indices[0]}"
        contiguous -> "${noun}s #${indices.first()} to #${indices.last()}"
        else -> "${noun}s " + indices.dropLast(1).joinToString(", ") { "#$it" } + " and #${indices.last()}"
    }
}

private val BEYOND_THE_BOUND = String.format(
    Locale.US,
    "Permafrost shows only the first %,d addresses of each branch (#0 to " +
        "#%,d). Other wallets may not look further, so coins sent here could be missed. " +
        "In Sparrow, send to an address below #%,d.",
    SINGLE_SIG_ADDRESS_GAP, SINGLE_SIG_ADDRESS_GAP - 1, SINGLE_SIG_ADDRESS_GAP,
)

private const val CHECK_THE_ADDRESS = "Check the address in Sparrow and make the transaction again."

private const val ONLY_FIVE_ADDRESS_TYPES =
    "Permafrost pays only standard addresses (P2PKH, P2SH, P2WPKH, P2WSH and P2TR). $CHECK_THE_ADDRESS"

private const val SIGHASH_ALL_ONLY =
    "Permafrost signs only with SIGHASH_ALL, which covers the whole transaction. Make the transaction " +
        "again with the default signature type."

/** A PSBT that may have been tampered with: the safe next step. */
private const val MAKE_IT_AGAIN = "The PSBT may have been tampered with. Don't use it: make the transaction again in Sparrow."

/**
 * Why Permafrost won't sign a transaction because of one of its outputs: one that is not one of the
 * five address types (`OutputAddressRule`), or one decided as the review decides it
 * (`PsbtOutputClassifier`), so the review's flag on an output and the refusal always agree.
 */
sealed class OutputSigningRefusal {
    abstract val outputIndex: Int

    /** The reason alone, naming no output. */
    abstract val detail: String

    val message: String get() = "Output #$outputIndex: $detail"

    internal open val groupKey: String get() = detail

    /** The paragraph for [count] outputs that share this [groupKey], with this one as the example. */
    internal open fun groupDetail(count: Int): String = detail

    /**
     * An entry names a key of this wallet's seed, but the output pays neither that key on the
     * wallet's branches nor any address the gap scan finds: an attacker's address passed off as change.
     */
    data class ClaimMismatch(override val outputIndex: Int) : OutputSigningRefusal() {
        override val detail: String
            get() = "The PSBT marks this output as this wallet's, but it doesn't pay this wallet: someone " +
                "may be trying to pass off their address as your change. Don't use this transaction, and " +
                "check the computer that made it."

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "The PSBT marks these outputs as this wallet's, but they don't pay this wallet: someone may " +
                "be trying to pass off their addresses as your change. Don't use this transaction, and " +
                "check the computer that made it."
    }

    /**
     * Pays this wallet at or past `AddressIndexBound`: further than the app shows or scans, and further
     * than a wallet may look, so the coins could be lost or held to ransom.
     */
    data class UntrackedIndex(
        override val outputIndex: Int,
        val isChange: Boolean,
        val index: Long,
    ) : OutputSigningRefusal() {
        private val address: String get() = "${if (isChange) "change" else "receive"} address #${"%,d".format(Locale.US, index)}"

        override val detail: String
            get() = "This output pays this wallet's $address. $BEYOND_THE_BOUND"

        override val groupKey: String get() = "untracked"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs pay this wallet at addresses such as $address. $BEYOND_THE_BOUND"
    }

    /**
     * A version 1 witness program of 2 to 40 bytes but not 32: it reads `bc1p…` like a Taproot address,
     * but only a 32-byte program is Taproot (BIP-341). Anyone can spend the rest; miners have.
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
     * A P2TR output whose 32 bytes are no x-only public key (BIP-341): about half of all 32-byte values.
     * Its `bc1p…` address is valid, but no key or script can ever spend it.
     */
    data class TaprootInvalidKey(override val outputIndex: Int) : OutputSigningRefusal() {
        override val detail: String
            get() = "This output pays a Taproot address whose key isn't valid. Coins sent to it could never " +
                "be spent. $CHECK_THE_ADDRESS"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs pay Taproot addresses whose keys aren't valid. Coins sent to them could never " +
                "be spent. $CHECK_THE_ADDRESS"
    }

    /** A witness program of [version] 2 to 16, any length: no soft fork gives these rules yet, so anyone can spend it. */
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

    /** A version 0 witness program that is not 20 or 32 bytes long: BIP-141 makes it unspendable. */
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

    /** A standard template written with a longer push than it needs: not the address it resembles. */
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

    data class DataOutput(override val outputIndex: Int) : OutputSigningRefusal() {
        override val detail: String
            get() = "This output carries data (OP_RETURN) and pays no address. Any coins sent to it " +
                "are lost. $ONLY_FIVE_ADDRESS_TYPES"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs carry data (OP_RETURN) and pay no address. Any coins sent to them are " +
                "lost. $ONLY_FIVE_ADDRESS_TYPES"
    }

    data class NoAddress(override val outputIndex: Int) : OutputSigningRefusal() {
        override val detail: String
            get() = "This output pays a bare script, not an address. Its coins could be taken by " +
                "anyone, or lost. $ONLY_FIVE_ADDRESS_TYPES"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These outputs pay bare scripts, not addresses. Their coins could be taken by anyone, " +
                "or lost. $ONLY_FIVE_ADDRESS_TYPES"
    }

    companion object {
        fun describe(refusals: List<OutputSigningRefusal>): String =
            refusals.groupBy { it.groupKey }.values.joinToString("\n\n") { group ->
                "${numberedLabel("Output", group.map { it.outputIndex })}: ${group.first().groupDetail(group.size)}"
            }
    }
}

/**
 * Why Permafrost won't sign one input, and so the PSBT it is in. [describe] gives one paragraph per
 * distinct reason, naming every input it applies to: four inputs refused for one reason read as one.
 */
sealed class InputSigningRefusal {
    abstract val inputIndex: Int

    /** The reason alone, naming no input. */
    abstract val detail: String

    val message: String get() = "Input #$inputIndex: $detail"

    /** The [detail], unless that names this input's own key: one paragraph per reason, whatever the keys. */
    internal open val groupKey: String get() = detail

    /** The paragraph for [count] inputs that share this [groupKey], with this one as the example. */
    internal open fun groupDetail(count: Int): String = detail

    data class NotThisWallet(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "This coin isn't this wallet's: the input names no key of this wallet's seed. " +
                "Permafrost signs only when every input is a coin of this wallet. If the coin is yours, " +
                "sign with the wallet that holds it."
    }

    data class SeveralKeys(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "This input names more than one key of this wallet's seed. A coin of this " +
                "wallet is paid to exactly one of its keys. $MAKE_IT_AGAIN"
    }

    /** The seed has another key at [keyPath] than the one named, or the coin's script pays another key. */
    data class KeyMismatch(
        override val inputIndex: Int,
        val keyPath: String,
    ) : InputSigningRefusal() {
        override val detail: String
            get() = "This input names the key at $keyPath, but its coin isn't paid to this wallet's " +
                "key at that path. Permafrost signs only coins of this wallet's own addresses. $MAKE_IT_AGAIN"

        override val groupKey: String get() = "key mismatch"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These inputs name keys of this wallet, such as the key at $keyPath, but their coins " +
                "aren't paid to those keys. Permafrost signs only coins of this wallet's own " +
                "addresses. $MAKE_IT_AGAIN"
    }

    /**
     * A key of this seed off the open wallet's receive and change branches: another account, address
     * type or wallet of the same seed, or the master key. [keyPath] is as the PSBT declares it.
     */
    data class OutsideWallet(
        override val inputIndex: Int,
        val keyPath: String,
        val accountPath: String,
    ) : InputSigningRefusal() {
        private val key: String get() = if (keyPath == "m") "the master key (m)" else "the key at $keyPath"

        /** The number of the account whose receive or change address the key is, if it is this wallet's kind. */
        internal val otherAccount: Long?
            get() {
                val path = KeyPath(keyPath).path
                val account = path.getOrNull(2)?.takeIf(DeterministicWallet::isHardened) ?: return null
                val accounts = KeyPath(accountPath).path.dropLast(1)
                return addressPath(path, accounts + account)?.let { account - DeterministicWallet.hardenedKeyIndex }
            }

        override val detail: String
            get() = "This input needs $key. That key comes from this wallet's seed, but it is outside the " +
                "account in use. If it belongs to another account, switch to that account and export the " +
                "PSBT again."

        override val groupKey: String get() = "outside $accountPath"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These inputs need keys that come from this wallet's seed, such as $key, but they are " +
                "outside the account in use. If they belong to another account, switch to that account " +
                "and export the PSBT again."
    }

    data class AlreadyFinalized(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "This input is already finalized. Permafrost signs a transaction only when it can sign " +
                "every input itself. Export an unsigned PSBT from Sparrow."
    }

    /** A Taproot field (BIP-371) on an input: no coordinator writes one on a P2WPKH coin. */
    data class TaprootFields(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "This input carries Taproot data. Permafrost signs only native segwit (P2WPKH) " +
                "coins, which never have any, so this PSBT is malformed or has been tampered with. " +
                "Don't use it: make the transaction again in Sparrow."

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These inputs carry Taproot data. Permafrost signs only native segwit (P2WPKH) coins, " +
                "which never have any, so this PSBT is malformed or has been tampered with. Don't " +
                "use it: make the transaction again in Sparrow."
    }

    /**
     * Several inputs, and this one lacks its previous transaction: its amount, and so the fee shown,
     * can't be verified (the BIP-143 fee attack, CVE-2020-14199; `FeeVerification`).
     */
    data class MissingPreviousTransaction(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "Previous transaction missing, so the fee cannot be verified. Re-export the PSBT " +
                "with non-witness UTXOs included."
    }

    /** Any type but SIGHASH_ALL lets the transaction change after signing, or is undefined for the input. */
    data class SighashNotAllowed(
        override val inputIndex: Int,
        val sighashType: Int,
    ) : InputSigningRefusal() {
        override val detail: String
            // Rendered unsigned: PSBT_IN_SIGHASH_TYPE is parsed as a signed Int, so the offending
            // value is often negative and "0x-1" would tell the user nothing.
            get() = "This input asks for signature type ${hex()}. $SIGHASH_ALL_ONLY"

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "These inputs ask for signature type ${hex()}. $SIGHASH_ALL_ONLY"

        private fun hex() = "0x${sighashType.toUInt().toString(16)}"
    }

    /** The signature failed the check every one gets before any is released (`PsbtSigner.signatureVerifies`). */
    data class SignatureNotVerified(override val inputIndex: Int) : InputSigningRefusal() {
        override val detail: String
            get() = "The signature made for this input didn't verify, so no signed transaction was released. That " +
                "is a fault in this device or in Permafrost, not in the transaction: don't sign " +
                "with this device until the cause is known."

        override fun groupDetail(count: Int): String = if (count == 1) detail else
            "The signatures made for these inputs didn't verify, so no signed transaction was released. That is a " +
                "fault in this device or in Permafrost, not in the transaction: don't sign with " +
                "this device until the cause is known."
    }

    data class Other(
        override val inputIndex: Int,
        val reason: String,
    ) : InputSigningRefusal() {
        override val detail: String get() = "Permafrost won't sign this input: $reason."
    }

    companion object {
        fun describe(refusals: List<InputSigningRefusal>): String =
            refusals.groupBy { it.groupKey }.values.joinToString("\n\n") { group ->
                "${numberedLabel("Input", group.map { it.inputIndex })}: ${group.first().groupDetail(group.size)}"
            }

        /**
         * An input bitcoin-kmp declined to sign, a fallback: `SigningGate` refuses every input it
         * would decline. Its reason is the library's text, which is not shown.
         */
        fun declined(inputIndex: Int): InputSigningRefusal = Other(inputIndex, "it couldn't be checked")
    }
}

/**
 * [satoshis] as Permafrost writes an amount in sats, in English (US) whatever the phone's
 * region: with a comma between thousands, "1,234,567 sats", and "1 sat" for one.
 */
fun formatSats(satoshis: Long): String =
    if (satoshis == 1L) "1 sat" else String.format(Locale.US, "%,d sats", satoshis)

/** The genesis block of the chain a wallet is on, which names it: mainnet, or testnet4. */
fun chainHash(isTestnet: Boolean): BlockHash =
    if (isTestnet) Block.Testnet4GenesisBlock.hash else Block.LivenetGenesisBlock.hash

/**
 * Null when the sum, or an amount, is outside 0 to 21 million BTC, the range consensus allows.
 * Checked term by term so it can't overflow: `sumOf` would wrap, and about 4,400 outputs of 21
 * million BTC each would add up to a negative total that passes the comparison with the inputs.
 */
fun moneyTotal(amounts: List<Long>): Long? {
    val maxMoney = Satoshi.MAX_MONEY.sat
    var total = 0L
    for (amount in amounts) {
        if (amount !in 0..maxMoney) return null
        total += amount  // Both terms are at most maxMoney
        if (total > maxMoney) return null
    }
    return total
}
