package com.gorunjinian.metrovault.feature.transaction

import android.annotation.SuppressLint
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gorunjinian.metrovault.core.logging.AppLog
import com.gorunjinian.metrovault.core.qr.AnimatedQRResult
import com.gorunjinian.metrovault.core.qr.OutputFormat
import com.gorunjinian.metrovault.core.qr.QRCodeUtils
import com.gorunjinian.metrovault.core.qr.QRDensity
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.PsbtDetails
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.domain.service.scan.CompletedScan
import com.gorunjinian.metrovault.domain.service.scan.ScannedPayload
import com.gorunjinian.metrovault.feature.scan.mismatchMessage
import com.gorunjinian.metrovault.feature.transaction.components.OutputWithType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ScanPSBTViewModel"

/**
 * Appended to a refusal for missing previous transactions. Permafrost has no override: the way on
 * is a PSBT that carries them, which Sparrow exports for a keystore it knows as a Krux.
 */
private const val PREVIOUS_TRANSACTIONS_NOTE =
    "Permafrost signs a transaction with more than one input only when the PSBT carries the " +
        "previous transaction of every input. In Sparrow, import this wallet's keystore through the " +
        "Krux pane (Airgapped Hardware Wallet, then Krux), so the PSBTs it exports include them, and " +
        "export this PSBT again."

private const val QR_FAILED = "Couldn't draw that QR code. The previous one is still shown."

/** What this screen takes, to follow "This QR code holds …, not". */
private const val EXPECTED = "a transaction to sign"

/** Whether this refusal is for missing previous transactions. */
internal val Wallet.PsbtSigningResult.Failure.missesPreviousTransactions: Boolean
    get() = refusals.any { it is InputSigningRefusal.MissingPreviousTransaction }

/** What the review shows for this refusal; missing previous transactions say how to get them. */
internal val Wallet.PsbtSigningResult.Failure.reviewMessage: String
    get() = if (missesPreviousTransactions) "$message\n\n$PREVIOUS_TRANSACTIONS_NOTE" else message

/**
 * The Sign PSBT flow: a scanned PSBT is reviewed, signed, and shown as a QR again. Each [Stage]
 * holds only what it shows, so moving to another stage can't leave stale state behind.
 */
class ScanPSBTViewModel(application: Application) : AndroidViewModel(application) {

    @SuppressLint("StaticFieldLeak")
    private val context = application.applicationContext

    private val wallet: Wallet by lazy { Wallet.getInstance(context) }

    sealed interface Stage {
        /** The camera is up; [error] says why the last scan wasn't taken. */
        data class Scanning(val error: String = "") : Stage

        data object Parsing : Stage

        /**
         * @property signBlockedReason Why signing is blocked ([Wallet.signingBlockedReason]: a
         *   message-signing request or silent-payment fields); [Wallet.signPsbt] checks again
         */
        data class Reviewing(
            val psbt: String,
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

    /** [outputFormat] starts as the scanned PSBT's format, so the reply goes back the same way. */
    data class UiState(
        val stage: Stage = Stage.Scanning(),
        val outputFormat: OutputFormat = OutputFormat.UR_LEGACY,
        val density: QRDensity = QRDensity.HIGH
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    /** Parsing, signing or drawing in progress; replaced by the next one, cancelled on scanning again. */
    private var work: Job? = null

    /** Whether [scan] is a PSBT to review; otherwise says why not, and the camera keeps scanning. */
    fun onScan(scan: CompletedScan): Boolean {
        when (val payload = scan.payload) {
            is ScannedPayload.Psbt -> open(payload.base64, payload.replyFormat)
            else -> {
                setStage(Stage.Scanning(payload.mismatchMessage(EXPECTED)))
                return false
            }
        }
        return true
    }

    /** Back to the camera, for Cancel on the review and "Sign Another Transaction". */
    fun scanAgain() {
        work?.cancel()
        setStage(Stage.Scanning())
    }

    private fun open(psbt: String, replyFormat: OutputFormat) {
        _uiState.update { it.copy(stage = Stage.Parsing, outputFormat = replyFormat) }
        work?.cancel()
        work = viewModelScope.launch {
            // Classifying outputs can scan the wallet's addresses, so both run off the main thread
            val review = inBackground("Parsing the PSBT") {
                val details = wallet.getPsbtDetails(psbt) ?: return@inBackground null
                val ownership = wallet.classifyPsbtOutputs(psbt, details.outputs.map { it.address })
                Stage.Reviewing(
                    psbt = psbt,
                    details = details,
                    outputs = details.outputs.zip(ownership) { output, owner -> OutputWithType.of(output, owner) },
                    signBlockedReason = wallet.signingBlockedReason(psbt)
                )
            }
            setStage(review ?: Stage.Scanning("Failed to parse PSBT. Invalid format or unsupported transaction type."))
        }
    }

    /** Signs the PSBT under review. */
    fun sign() {
        // What every outcome builds on: the previous attempt's error is gone
        val review = (_uiState.value.stage as? Stage.Reviewing ?: return)
            .copy(isSigning = false, error = "")
        // Blocked by the signing gates (the button is disabled too)
        if (review.signBlockedReason != null) return
        work?.cancel()
        signWith(review)
    }

    private fun signWith(review: Stage.Reviewing) {
        setStage(review.copy(isSigning = true))
        work?.cancel()
        work = viewModelScope.launch {
            val signing = inBackground("Signing") { wallet.signPsbt(review.psbt) }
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
                val shown = inBackground("Drawing the signed PSBT") {
                    drawQr(signing.signedPsbt, state.outputFormat, state.density)
                        ?.let { qr -> Stage.Signed(signing, qr) }
                }
                shown ?: review.copy(error = "Failed to generate QR code")
            }
        }
    }

    // ==================== The signed QR ====================

    fun setOutputFormat(format: OutputFormat) = redraw(format = format)

    fun setDensity(density: QRDensity) = redraw(density = density)

    /**
     * Draws the signed QR with what changed. The choice is kept only once its QR is drawn, so the
     * selectors and the QR on screen never disagree.
     */
    private fun redraw(
        format: OutputFormat = _uiState.value.outputFormat,
        density: QRDensity = _uiState.value.density
    ) {
        val state = _uiState.value
        val current = state.stage as? Stage.Signed ?: return
        val unchanged = format == state.outputFormat && density == state.density
        // A drawing in progress still has to be replaced, even by what's already shown
        if (unchanged && !current.isDrawingQr) return
        // What every outcome builds on
        val signed = current.copy(isDrawingQr = false, error = "")
        setStage(signed.copy(isDrawingQr = true))
        work?.cancel()
        work = viewModelScope.launch {
            val qr = inBackground("Drawing the QR") { drawQr(signed.signing.signedPsbt, format, density) }
            if (qr == null) {
                setStage(signed.copy(error = QR_FAILED))
            } else {
                _uiState.update {
                    it.copy(stage = signed.copy(qr = qr), outputFormat = format, density = density)
                }
            }
        }
    }

    private fun drawQr(content: String, format: OutputFormat, density: QRDensity) =
        QRCodeUtils.generateSmartPSBTQR(content, format = format, density = density)

    // ==================== Helpers ====================

    private fun setStage(stage: Stage) = _uiState.update { it.copy(stage = stage) }

    /**
     * Runs [block] off the main thread. An exception is logged and becomes null, so its text never
     * reaches the screen (release builds rename classes, and it means nothing to the user anyway).
     */
    private suspend fun <T> inBackground(what: String, block: () -> T): T? = try {
        withContext(Dispatchers.Default) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.e(TAG, e) { "$what failed" }
        null
    }
}
