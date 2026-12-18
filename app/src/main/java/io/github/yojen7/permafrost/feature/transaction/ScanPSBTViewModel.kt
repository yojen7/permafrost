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
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import kotlin.coroutines.cancellation.CancellationException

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

/** Whether this refusal is for missing previous transactions. */
internal val Wallet.PsbtSigningResult.Failure.missesPreviousTransactions: Boolean
    get() = refusals.any { it is InputSigningRefusal.MissingPreviousTransaction }

/** What the review shows for this refusal; missing previous transactions say how to get them. */
internal val Wallet.PsbtSigningResult.Failure.reviewMessage: String
    get() = withPreviousTransactionsNote(message, refusals)

/** What the review shows, before Sign, for this refusal of the signing gate. */
internal val SigningRefusal.reviewMessage: String
    get() = withPreviousTransactionsNote(message, inputs)

/**
 * The review of [psbt] for the wallet whose key is [key], whose [details] were read: each output with what the wallet says of it
 * ([ownership]: null without a wallet's keys, and no output is then shown as its own), and why the
 * signing gate refuses it ([refusal]).
 *
 * Without the wallet's keys (wiped as the session ended, say), or when either answer throws, the
 * outputs were not checked. That is no fault of the PSBT, so the review is still shown, and it
 * stays closed: an output that couldn't be judged is shown as someone else's, and Sign is off with
 * the gate's own reason when it gave one, else with [WALLET_CHECK_FAILED]. A gate that answers "no
 * refusal" after the outputs couldn't be judged is not taken at its word.
 */
internal fun reviewOf(
    psbt: String,
    key: WalletKey,
    details: PsbtDetails,
    ownership: () -> List<PsbtOutputOwnership>?,
    refusal: () -> SigningRefusal?,
): ScanPSBTViewModel.Stage.Reviewing {
    val judged = try {
        ownership()
    } catch (_: Exception) {
        null
    }
    val owners = judged ?: details.outputs.map { PsbtOutputOwnership.External }
    val refused = try {
        refusal()?.reviewMessage
    } catch (_: Exception) {
        WALLET_CHECK_FAILED
    }
    // zip would drop the outputs past the shorter list without a word
    require(owners.size == details.outputs.size) { "an ownership for every output" }
    return ScanPSBTViewModel.Stage.Reviewing(
        psbt = psbt,
        key = key,
        details = details,
        outputs = details.outputs.zip(owners) { output, owner -> OutputWithType.of(output, owner) },
        signBlockedReason = refused ?: WALLET_CHECK_FAILED.takeIf { judged == null }
    )
}

private fun withPreviousTransactionsNote(message: String, refusals: List<InputSigningRefusal>): String =
    if (refusals.any { it is InputSigningRefusal.MissingPreviousTransaction }) "$message\n\n$PREVIOUS_TRANSACTIONS_NOTE" else message

/**
 * The Sign PSBT flow: a scanned PSBT is reviewed, signed, and shown as a QR again. Each [Stage]
 * holds only what it shows, so moving to another stage can't leave stale state behind.
 *
 * A plain class, owned by the Sign screen, which calls [close] when it leaves the stack.
 */
class ScanPSBTViewModel internal constructor(application: Application, initial: UiState) {

    constructor(application: Application) : this(application, UiState())

    private val wallet: Wallet by lazy { Wallet.getInstance(application.applicationContext) }

    // Made on first use: the flow's decisions that start no work need no main thread
    private val scope by lazy { Scope(Dispatch.mainImmediate) }

    sealed interface Stage {
        /** The camera is up; [error] says why the last scan wasn't taken. */
        data class Scanning(val error: String = "") : Stage

        data object Parsing : Stage

        /**
         * @property key The key of the wallet that was open when the PSBT was scanned, which the
         *   review was checked against. Sign is given this same one, so a wallet opened in its
         *   place since, or a session that has ended, signs nothing ([Wallet.signingKey]).
         * @property signBlockedReason Why the wallet won't sign it ([Wallet.signingRefusal], the
         *   signing gate); Sign is then disabled, and [Wallet.signPsbt] checks again
         */
        data class Reviewing(
            val psbt: String,
            val key: WalletKey,
            val details: PsbtDetails,
            val outputs: List<OutputWithType>,
            val signBlockedReason: String?,
            val isSigning: Boolean = false,
            val error: String = ""
        ) : Stage

        data class Signed(
            val signing: Wallet.PsbtSigningResult.Success,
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
            open(payload.base64)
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
        setStage(Stage.Scanning())
    }

    private fun open(psbt: String) {
        setStage(Stage.Parsing)
        work?.cancel()
        work = scope.launch {
            // Classifying outputs can scan the wallet's addresses, so both run off the main thread
            val review = inBackground {
                // The wallet that is open now: the review and the signing both ask this key
                val key = wallet.signingKey()
                val details = wallet.getPsbtDetails(psbt, key) ?: return@inBackground null
                // Without the wallet's keys no output can be shown as its own; the gate refuses then
                reviewOf(psbt, key, details, { wallet.classifyPsbtOutputs(psbt, key) }, { wallet.signingRefusal(psbt, key) })
            }
            setStage(review ?: Stage.Scanning("Failed to parse PSBT. Invalid format or unsupported transaction type."))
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
            val signing = inBackground { wallet.signPsbt(review.psbt, review.key) }
            setStage(outcome(review, signing))
        }
    }

    /** Where signing [review] goes next: the signed QR, or the review saying why not. */
    private suspend fun outcome(review: Stage.Reviewing, signing: Wallet.PsbtSigningResult?): Stage {
        val state = _uiState.value
        return when (signing) {
            null -> review.copy(error = "Something went wrong while signing. Try again.")
            is Wallet.PsbtSigningResult.Failure -> review.copy(error = signing.reviewMessage)
            is Wallet.PsbtSigningResult.Success -> {
                val shown = inBackground {
                    drawQr(signing.signedPsbt, state.density)
                        ?.let { qr -> Stage.Signed(signing, qr) }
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
            val qr = inBackground { drawQr(signed.signing.signedPsbt, density) }
            if (qr == null) {
                setStage(signed.copy(error = QR_FAILED))
            } else {
                _uiState.update {
                    it.copy(stage = signed.copy(qr = qr), density = density)
                }
            }
        }
    }

    private fun drawQr(content: String, density: QRDensity) =
        QRCodeUtils.generateSmartPSBTQR(content, density = density)

    /** The screen is gone: stops any parsing, signing or drawing. Nothing is shown after it. */
    fun close() {
        work = null
        scope.cancel()
    }

    // ==================== Helpers ====================

    private fun setStage(stage: Stage) = _uiState.update { it.copy(stage = stage) }

    /**
     * Runs [block] off the main thread. An exception becomes null, so its text never reaches the
     * screen (release builds rename classes, and it means nothing to the user anyway).
     */
    private suspend fun <T> inBackground(block: () -> T): T? = try {
        withContext(Dispatch.background) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
