package io.github.yojen7.permafrost.feature.transaction

import android.app.Application
import io.github.yojen7.permafrost.core.qr.AnimatedQRResult
import io.github.yojen7.permafrost.core.qr.PSBTQREncoder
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
 * Missing previous transactions have no override: the way on is a PSBT that carries them, which
 * Sparrow exports for a keystore imported through its Jade or Krux pane. Both read the `crypto-output`
 * UR export as is (Krux's `sh()` wrapping applies to descriptor text only); Jade is named to match
 * the export screen.
 */
private const val PREVIOUS_TRANSACTIONS_NOTE =
    "Permafrost signs a transaction with more than one input only when the PSBT carries the " +
        "previous transaction of every input. In Sparrow, import this wallet's keystore through the " +
        "Jade pane (Airgapped Hardware Wallet, then Jade), so the PSBTs it exports include them, and " +
        "export this PSBT again."

/** Signed, but its QR not drawn: the signed bytes are zeroed, so Sign must sign again. */
private const val SIGNED_QR_FAILED =
    "The transaction was signed, but its QR code couldn't be drawn, so the signature was discarded. Tap " +
        "Sign to sign it again."

private const val QR_FAILED = "Couldn't draw the QR code at this density. The previous one is still shown."

private val SigningRefusal.lacksPreviousTransaction: Boolean
    get() = inputs.any { it is InputSigningRefusal.MissingPreviousTransaction }

/** Before Sign and after it: missing previous transactions say how to get them. */
internal val SigningRefusal.reviewMessage: String
    get() = if (lacksPreviousTransaction) "$message\n\n$PREVIOUS_TRANSACTIONS_NOTE" else message

/**
 * What a refusal's page says over the outputs and inputs it names. For a single one that is its reason
 * alone, as the page shows which it is; but not where the message has more to say: which account to
 * switch to, or how to get the previous transactions.
 */
internal val SigningRefusal.reason: String
    get() = (outputs.map { it.detail } + inputs.map { it.detail }).singleOrNull()
        ?.takeIf { otherAccount == null && !lacksPreviousTransaction } ?: reviewMessage

internal fun reviewing(psbt: ByteArray, key: WalletKey, review: Review.Readable) = ScanPSBTViewModel.Stage.Reviewing(
    psbt = psbt,
    key = key,
    details = review.details,
    outputs = review.details.outputs.zip(review.outputs, ::OutputWithType),
    refusal = review.refusal,
)

/**
 * The Sign PSBT flow: a scanned PSBT is reviewed, signed, and shown as a QR again. Each [Stage] holds
 * only what it shows, so moving on can't leave stale state behind. The Sign screen calls [close].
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
         * Sign is given these same [psbt] bytes and this same [key], so a wallet opened in its place
         * since, or an ended session, signs nothing. One with a [refusal] has no Sign, and
         * [Signer.sign] checks again anyway.
         */
        data class Reviewing(
            val psbt: ByteArray,
            val key: WalletKey,
            val details: PsbtDetails,
            val outputs: List<OutputWithType>,
            val refusal: SigningRefusal?,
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
     * A second press while signing (an accessibility action or a fast double tap past the disabled
     * button) starts no second signing.
     */
    fun sign() {
        val current = _uiState.value.stage as? Stage.Reviewing ?: return
        if (current.isSigning) return
        val review = current.copy(error = "")
        // Refused by the signing gate (there is no button either)
        if (review.refusal != null) return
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

    private suspend fun outcome(review: Stage.Reviewing, signing: Signed?): Stage {
        val state = _uiState.value
        return when (signing) {
            null -> review.copy(error = "Signing stopped before it finished, and no signed transaction was released. Tap Sign to try again.")
            // A signature that didn't verify is a fault of this device: no second try on this review
            is Signed.Refused -> if (signing.refusal.inputs.any { it is InputSigningRefusal.SignatureNotVerified }) {
                review.copy(refusal = signing.refusal)
            } else {
                review.copy(error = signing.refusal.reviewMessage)
            }
            is Signed.Ok -> {
                val shown = inBackground {
                    drawQr(signing.psbt, state.density)
                        ?.let { qr -> Stage.Signed(signing.psbt, qr) }
                }
                shown ?: review.copy(error = SIGNED_QR_FAILED)
            }
        }
    }

    /** The choice is kept only once its QR is drawn, so the selector and the QR shown never disagree. */
    fun setDensity(density: QRDensity) {
        val state = _uiState.value
        val current = state.stage as? Stage.Signed ?: return
        val unchanged = density == state.density
        // A drawing in progress still has to be replaced, even by what's already shown
        if (unchanged && !current.isDrawingQr) return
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

    private fun drawQr(content: ByteArray, density: QRDensity) = PSBTQREncoder.generateSmartPSBTQR(content, density)

    /** The screen is gone: stops any parsing, signing or drawing. Nothing is shown after it. */
    fun close() {
        work = null
        scope.cancel()
        forget()
    }

    /** Zeroes the signed PSBT on screen, if there is one: it was shown, and is not kept. */
    private fun forget() {
        (_uiState.value.stage as? Stage.Signed)?.psbt?.fill(0)
    }

    private fun setStage(stage: Stage) = _uiState.update { it.copy(stage = stage) }

    /**
     * Off the main thread. An exception becomes null, so its text never reaches the screen. Work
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
