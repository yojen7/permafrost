package io.github.yojen7.permafrost.signer

import io.github.yojen7.permafrost.btc.DeterministicWallet.hardened
import io.github.yojen7.permafrost.btc.DeterministicWallet.hardenedKeyIndex
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.signer.internal.PsbtAnalyzer
import io.github.yojen7.permafrost.signer.internal.PsbtOutputClassifier
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.PsbtUtils
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope

/**
 * The signing core's one door. The review and the signing each parse the same bytes, keep nothing
 * between them, and ask the signing gate (`SigningGate`) both times; both take the same [WalletKey],
 * and a key no longer open signs nothing. No wallet state, session, screen, thread or I/O here.
 */
object Signer {

    const val CANNOT_REVIEW =
        "This transaction couldn't be read, so it can't be reviewed. Export it from Sparrow again and scan it once more."

    /**
     * When the outputs couldn't be judged (keys wiped, or the check threw), the PSBT is still
     * reviewed, but closed: every output shows as someone else's, and the refusal is the gate's, else
     * [WALLET_CHECK_FAILED], never none. A key closed by the end refuses whatever the gate answered.
     */
    fun review(psbt: ByteArray, key: WalletKey): Review {
        val parsed = PsbtUtils.readPsbt(psbt)
        val details = parsed?.let { PsbtAnalyzer.getPsbtDetails(it, key.network == Network.TESTNET) }
            ?: return Review.Unreadable(SigningRefusal(CANNOT_REVIEW))
        // An account with no scope is the wallet's fault, not the PSBT's: nothing is checked
        val scope = try {
            scopeOf(key)
        } catch (_: Exception) {
            null
        }
        val judged = try {
            scope?.let { PsbtOutputClassifier.classify(parsed, key, it) }
        } catch (_: Exception) {
            null
        }
        val gate = try {
            scope?.let { SigningGate.refusal(parsed, key, it) }
        } catch (_: Exception) {
            // Keep internal exception text out of the UI
            SigningRefusal(PsbtSigner.UNREADABLE)
        }
        val refusal = when {
            !key.isOpen -> SigningRefusal(WALLET_CHECK_FAILED)
            gate != null -> gate
            judged == null -> SigningRefusal(WALLET_CHECK_FAILED)
            else -> null
        }
        // Another account's payment is judged there: here its own change would read as someone else's trick
        val outputs = judged.takeIf { refusal?.otherAccount == null } ?: details.outputs.map { PsbtOutputOwnership.External }
        return Review.Readable(details, outputs, refusal)
    }

    /**
     * Signs every input of [psbt] with [key], the key its review was given, or none: `SigningGate`
     * is asked again here, with no override, and a key no longer open is refused, as the wallet that
     * reviewed the PSBT is not there to sign it.
     */
    fun sign(psbt: ByteArray, key: WalletKey): Signed = PsbtSigner.signPsbt(psbt, key, scopeOf(key))

    /**
     * [psbt] as the review and the signing read it, for the scan to refuse early what they would
     * not read; null when they would not.
     */
    fun read(psbt: ByteArray): Psbt? = PsbtUtils.readPsbt(psbt)

    /** The version of a PSBT that [read] gives null for because it is not version 0, else null. */
    fun unreadVersion(psbt: ByteArray): Long? = PsbtUtils.unreadVersion(psbt)

    private fun scopeOf(key: WalletKey) = scopeOf(key.accountPath)

    /**
     * Any account but a BIP-84 one (`m/84'/0'/n'`, or `m/84'/1'/n'` on testnet) throws
     * [IllegalArgumentException]; it is never read as native segwit.
     */
    internal fun scopeOf(accountPath: KeyPath): SingleSigSigningScope {
        val path = accountPath.path
        require(
            path.size == 3 && path[0] == hardened(84) && (path[1] == hardened(0) || path[1] == hardened(1)) &&
                path[2] in hardenedKeyIndex until 2 * hardenedKeyIndex
        ) { "Permafrost has only BIP-84 native segwit accounts (m/84'/0'/n' or m/84'/1'/n')" }
        return SingleSigSigningScope(accountPath)
    }
}

sealed interface Review {

    data class Readable(
        val details: PsbtDetails,
        val outputs: List<PsbtOutputOwnership>,
        val refusal: SigningRefusal?,
    ) : Review {
        init {
            // Joined by position: a list too short would leave an output out without a word
            require(outputs.size == details.outputs.size) { "an ownership for every output" }
        }
    }

    data class Unreadable(val refusal: SigningRefusal) : Review
}

sealed interface Signed {

    /** Every input signed. [psbt] is the caller's own: it zeroes it once the QR is no longer shown. */
    class Ok(val psbt: ByteArray) : Signed

    /** Nothing is signed. */
    data class Refused(val refusal: SigningRefusal) : Signed
}
