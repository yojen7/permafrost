package io.github.yojen7.permafrost.signer

import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.signer.internal.PsbtAnalyzer
import io.github.yojen7.permafrost.signer.internal.PsbtOutputClassifier
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.PsbtUtils
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope

/**
 * The signing core's one door: a PSBT's bytes and a wallet's key in, a review or a signed PSBT out.
 *
 * The bytes are read once for the review and again, from the same bytes, for signing: nothing
 * parsed is kept between the two, and the signing gate (`SigningGate`) decides both times. The
 * caller gives both the same [WalletKey]; a key that is no longer open signs nothing.
 *
 * It knows no wallet state, session, vault, screen or thread, and does no I/O.
 */
object Signer {

    /** What a PSBT that can't be read is not reviewed with. */
    const val CANNOT_REVIEW = "Failed to parse PSBT. Invalid format or unsupported transaction type."

    /**
     * What the review shows for [psbt], for the wallet whose key is [key]: the transaction, which
     * outputs pay the wallet, and why it won't be signed, if it won't.
     *
     * Without the wallet's keys (wiped as the session ended, say), or when the outputs' check
     * throws, the outputs were not checked. That is no fault of the PSBT, so it is still reviewed,
     * closed: an output that couldn't be judged is shown as someone else's, and the refusal is the
     * gate's own when it gave one, else [WALLET_CHECK_FAILED]. A gate that answers "no refusal"
     * after the outputs couldn't be judged is not taken at its word. A key that is closed by the
     * end has checked nothing, whatever the gate answered.
     */
    fun review(psbt: ByteArray, key: WalletKey): Review {
        val parsed = try {
            PsbtUtils.readPsbt(psbt)
        } catch (_: Exception) {
            null
        }
        val details = parsed?.let { PsbtAnalyzer.getPsbtDetails(it, key.network == Network.TESTNET) }
            ?: return Review.Unreadable(SigningRefusal(CANNOT_REVIEW))
        // A wallet account with no scope is the wallet's fault, not the PSBT's: nothing is checked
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
        return Review.Readable(details, judged ?: details.outputs.map { PsbtOutputOwnership.External }, refusal)
    }

    /**
     * Signs every input of [psbt] with the wallet whose key is [key], the key its review was given,
     * or none.
     *
     * Each input must be a coin of the wallet, and the PSBT must pass every check of `SigningGate`,
     * asked again here: no silent-payment fields, not shaped like a message-signing request, native
     * segwit inputs only, keys of this network, no output passed off as this wallet's, and the
     * previous transaction of every input when there are several. Otherwise nothing is signed and
     * the reason is returned. There is no override. A key that is no longer open is refused too:
     * the wallet that reviewed the PSBT is not there to sign it.
     */
    fun sign(psbt: ByteArray, key: WalletKey): Signed = PsbtSigner.signPsbt(psbt, key, scopeOf(key))

    private fun scopeOf(key: WalletKey) = scopeOf(key.accountPath)

    /**
     * What the wallet at [accountPath] signs: the keys of its own account, in its own address type.
     * Any account but a BIP-84 one is refused with an [IllegalArgumentException], not read as
     * native segwit.
     */
    internal fun scopeOf(accountPath: KeyPath) =
        SingleSigSigningScope(accountPath, DerivationPaths.getScriptType(accountPath.toString()))
}

/** What [Signer.review] makes of a PSBT. */
sealed interface Review {

    /**
     * @property outputs what each output of [details] is to the wallet, in the same order: one for
     *   every output
     * @property refusal why the wallet won't sign it, for the review to show with Sign off; null
     *   when it signs every input
     */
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

    /** The bytes hold no PSBT Permafrost can read; there is nothing to show. */
    data class Unreadable(val refusal: SigningRefusal) : Review
}

/** What [Signer.sign] did. */
sealed interface Signed {

    /**
     * Every input carries this wallet's signature.
     *
     * @property psbt the signed PSBT, as bytes. The caller's own: it zeroes them once the QR is
     *   no longer shown.
     */
    class Ok(val psbt: ByteArray) : Signed

    /** Nothing is signed. */
    data class Refused(val refusal: SigningRefusal) : Signed
}
