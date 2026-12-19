package io.github.yojen7.permafrost.feature.transaction

import android.app.Application
import io.github.yojen7.permafrost.core.qr.AnimatedQRResult
import io.github.yojen7.permafrost.core.qr.QRCodeUtils
import io.github.yojen7.permafrost.core.qr.QRDensity
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.ReadState
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.State
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.signer.Signed
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/**
 * Appended to a refusal for missing previous transactions. Permafrost has no override: the way on
 * is a PSBT that carries them, which Sparrow exports for a keystore imported through its Jade or
 * Krux pane. Both panes accept Permafrost's `crypto-output` UR export without going through the
 * pane's text parser; the Krux pane's `sh()` wrapping applies only to plain descriptor text.
 * The note below names the Jade pane to match the export screen's instruction.
 */
private const val PREVIOUS_TRANSACTIONS_NOTE =
    "Permafrost signs a transaction with more than one input only when the PSBT carries the " +
        "previous transaction of every input. In Sparrow, import this wallet's keystore through the " +
        "Jade pane (Airgapped Hardware Wallet, then Jade), so the PSBTs it exports include them, and " +
        "export this PSBT again."

private const val QR_FAILED = "Couldn't draw that QR code. The previous one is still shown."

/**
 * What the review shows for this refusal of the signing gate, before Sign and after it: missing
 * previous transactions say how to get them.
 */
internal val SigningRefusal.reviewMessage: String
    get() = withPreviousTransactionsNote(message, inputs)

/**
 * The review stage for [psbt], as the signing core reviewed it for the wallet whose key is [key]:
 * each output with what the wallet says of it, and why Sign is off, if it is.
 */
internal fun reviewing(psbt: ByteArray, key: WalletKey, review: Review.Readable) = ScanPSBTViewModel.Stage.Reviewing(
    psbt = psbt,
    key = key,
    details = review.details,
    outputs = review.details.outputs.zip(review.outputs) { output, owner -> OutputWithType.of(output, owner) },
    signBlockedReason = review.refusal?.reviewMessage,
)

private fun withPreviousTransactionsNote(message: String, refusals: List<InputSigningRefusal>): String =
    if (refusals.any { it is InputSigningRefusal.MissingPreviousTransaction }) "$message\n\n$PREVIOUS_TRANSACTIONS_NOTE" else message

/**
 * The Sign PSBT flow: a scanned PSBT is reviewed, signed, and shown as a QR again. Each [Stage]
 * holds only what it shows, so moving to another stage can't leave stale state behind.
 *
 * A plain class, owned by the Sign screen, which calls [close] when it leaves the stack.
 *
 * @param signingKey the open wallet's key ([Wallet.signingKey])
 * @param sign [Signer.sign]
 * @param scope where the flow's work runs, on the main thread; made on first use
 */
class ScanPSBTViewModel internal constructor(
    private val signingKey: () -> WalletKey,
    private val sign: (ByteArray, WalletKey) -> Signed,
    scope: Lazy<Scope>,
    initial: UiState,
) {

    // The wallet is looked up on first use: the camera needs none
    constructor(application: Application) : this(lazy { Wallet.getInstance(application.applicationContext) })

    private constructor(wallet: Lazy<Wallet>) : this(
        signingKey = { wallet.value.signingKey() },
        sign = Signer::sign,
        scope = lazy { Scope(Dispatch.mainImmediate) },
        initial = UiState(),
    )

    private val scope by scope

    sealed interface Stage {
        /** The camera is up; [error] says why the last scan wasn't taken. */
        data class Scanning(val error: String = "") : Stage

        data object Parsing : Stage

        /**
         * @property psbt The PSBT as it was scanned: the bytes that were reviewed are the bytes
         *   Sign is given
         * @property key The key of the wallet that was open when the PSBT was scanned, which the
         *   review was checked against. Sign is given this same one, so a wallet opened in its
         *   place since, or a session that has ended, signs nothing ([Wallet.signingKey]).
         * @property signBlockedReason Why the wallet won't sign it ([Signer.review], the signing
         *   gate); Sign is then disabled, and [Signer.sign] checks again
         */
        data class Reviewing(
            val psbt: ByteArray,
            val key: WalletKey,
            val details: PsbtDetails,
            val outputs: List<OutputWithType>,
            val signBlockedReason: String?,
            val isSigning: Boolean = false,
            val error: String = ""
        ) : Stage

        /** @property psbt The signed PSBT's bytes, zeroed when this stage is left ([forget]). */
        data class Signed(
            val psbt: ByteArray,
            val qr: AnimatedQRResult,
            val isDrawingQr: Boolean = false,
            val error: String = ""
        ) : Stage
    }

    /** The signed PSBT is always drawn as `ur:crypto-psbt`; only its [density] is chosen. */
    data class UiState(
        val stage: Stage = Stage.Scanning(),
        val density: QRDensity = QRDensity.HIGH
    )

    private val _uiState = State(initial)
    val uiState: ReadState<UiState> = _uiState

    /** Parsing, signing or drawing in progress; replaced by the next one, cancelled on scanning again. */
    private var work: Job? = null

    /** Whether [payload] is a PSBT to review; otherwise says why not, and the camera keeps scanning. */
    fun onScan(payload: ScannedPayload): Boolean = when (payload) {
        is ScannedPayload.Psbt -> {
            // The flow's own copy: what is reviewed and signed is bytes no one else holds
            open(payload.bytes.copyOf())
            true
        }
        is ScannedPayload.Invalid -> {
            setStage(Stage.Scanning(payload.reason))
            false
        }
    }

    /** Back to the camera, for Cancel on the review and "Sign another". */
    fun scanAgain() {
        work?.cancel()
        forget()
        setStage(Stage.Scanning())
    }

    private fun open(psbt: ByteArray) {
        setStage(Stage.Parsing)
        work?.cancel()
        work = scope.launch {
            // Classifying outputs can scan the wallet's addresses, so both run off the main thread
            val review = inBackground {
                // The wallet that is open now: the review and the signing both ask this key
                val key = signingKey()
                when (val review = Signer.review(psbt, key)) {
                    is Review.Readable -> reviewing(psbt, key, review)
                    is Review.Unreadable -> Stage.Scanning(review.refusal.message)
                }
            }
            setStage(review ?: Stage.Scanning(Signer.CANNOT_REVIEW))
        }
    }

    /**
     * Signs the PSBT under review. Nothing while it is being signed already: a second press (the
     * button is disabled then, but an accessibility action or a fast double tap can still arrive)
     * starts no second signing.
     */
    fun sign() {
        val current = _uiState.value.stage as? Stage.Reviewing ?: return
        if (current.isSigning) return
        // What every outcome builds on: the previous attempt's error is gone
        val review = current.copy(error = "")
        // Blocked by the signing gates (the button is disabled too)
        if (review.signBlockedReason != null) return
        work?.cancel()
        signWith(review)
    }

    private fun signWith(review: Stage.Reviewing) {
        setStage(review.copy(isSigning = true))
        work?.cancel()
        work = scope.launch {
            var signed: ByteArray? = null
            try {
                val signing = inBackground { sign(review.psbt, review.key).also { signed = (it as? Signed.Ok)?.psbt } }
                setStage(outcome(review, signing))
            } finally {
                // However this ends, cancelled included, the signed bytes are kept only on screen
                if ((_uiState.value.stage as? Stage.Signed)?.psbt !== signed) signed?.fill(0)
            }
        }
    }

    /** Where signing [review] goes next: the signed QR, or the review saying why not. */
    private suspend fun outcome(review: Stage.Reviewing, signing: Signed?): Stage {
        val state = _uiState.value
        return when (signing) {
            null -> review.copy(error = "Something went wrong while signing. Try again.")
            is Signed.Refused -> review.copy(error = signing.refusal.reviewMessage)
            is Signed.Ok -> {
                val shown = inBackground {
                    drawQr(signing.psbt, state.density)
                        ?.let { qr -> Stage.Signed(signing.psbt, qr) }
                }
                shown ?: review.copy(error = "Failed to generate QR code")
            }
        }
    }

    // ==================== The signed QR ====================

    /**
     * Draws the signed QR at [density]. The choice is kept only once its QR is drawn, so the
     * selector and the QR on screen never disagree.
     */
    fun setDensity(density: QRDensity) {
        val state = _uiState.value
        val current = state.stage as? Stage.Signed ?: return
        val unchanged = density == state.density
        // A drawing in progress still has to be replaced, even by what's already shown
        if (unchanged && !current.isDrawingQr) return
        // What every outcome builds on
        val signed = current.copy(isDrawingQr = false, error = "")
        setStage(signed.copy(isDrawingQr = true))
        work?.cancel()
        work = scope.launch {
            val qr = inBackground { drawQr(signed.psbt, density) }
            if (qr == null) {
                setStage(signed.copy(error = QR_FAILED))
            } else {
                _uiState.update {
                    it.copy(stage = signed.copy(qr = qr), density = density)
                }
            }
        }
    }

    private fun drawQr(content: ByteArray, density: QRDensity) =
        QRCodeUtils.generateSmartPSBTQR(content, density = density)

    /** The screen is gone: stops any parsing, signing or drawing. Nothing is shown after it. */
    fun close() {
        work = null
        scope.cancel()
        forget()
    }

    // ==================== Helpers ====================

    /** Zeroes the signed PSBT on screen, if there is one: it was shown, and is not kept. */
    private fun forget() {
        (_uiState.value.stage as? Stage.Signed)?.psbt?.fill(0)
    }

    private fun setStage(stage: Stage) = _uiState.update { it.copy(stage = stage) }

    /**
     * Runs [block] off the main thread. An exception becomes null, so its text never reaches the
     * screen (release builds rename classes, and it means nothing to the user anyway). Work
     * cancelled meanwhile goes no further, whatever [block] threw: nothing is shown after it.
     */
    private suspend fun <T> inBackground(block: () -> T): T? = try {
        withContext(Dispatch.background) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        coroutineContext[Job]?.cancellation()?.let { throw it }
        null
    }
}
