package io.github.yojen7.permafrost.feature.transaction

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.qr.QrScannerView
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.LatestSlot
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.Work
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.ui.views.showMessage
import io.github.yojen7.permafrost.domain.service.scan.ScanSession
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import java.util.Locale

/**
 * The camera scanner behind Sign. It owns the camera, joins animated QRs, shows their progress,
 * and hands over each finished scan already classified; the screen only decides what to do with
 * the payload.
 *
 * It never asks for the camera permission: the system's dialog pauses the activity, and a pause
 * locks the app and ends the session. Setup and the unlock screen ask for it, while no session is
 * open; without it the Sign screen shows how to allow it instead of this.
 *
 * The camera runs from [start] until a scan is accepted or [stop].
 *
 * @param onCameraUnavailable Called on the main thread when the camera can't be opened
 * @param onScan Called on the main thread with each finished scan. Return true to accept it, which
 *   stops the camera, or false to keep scanning (and say why with [showError])
 */
class ScannerHost(
    context: Context,
    onCameraUnavailable: () -> Unit,
    private val onScan: (ScannedPayload) -> Boolean,
) : LinearLayout(context) {

    private val session = ScanSession()
    private var loop: Job? = null

    /** Whether the camera is scanning: started, and no scan accepted since. */
    val isScanning: Boolean get() = loop?.isActive == true

    // The camera reports codes on the main thread, where joining a frame (fountain codes) could
    // stall the UI, so they go to the loop in start(). Only the newest waits: one the loop has no
    // time for is dropped, and an animated code shows it again.
    private var frames = LatestSlot<Pair<Long, String>>()
    private var currentGeneration = 0L

    // The camera decodes the code it is held at many times over
    private var lastFrame: String? = null
    private val camera = QrScannerView(context, onCameraUnavailable) { text ->
        if (text != lastFrame) {
            lastFrame = text
            frames.offer(currentGeneration to text)
        }
    }

    private val viewfinder: View
    private val progress: View
    private val progressBar: ProgressBar
    private val progressText: TextView
    private val error: TextView

    init {
        orientation = VERTICAL
        LayoutInflater.from(context).inflate(R.layout.sign_scan, this)
        findViewById<FrameLayout>(R.id.scan_preview).addView(camera, 0)
        viewfinder = findViewById(R.id.scan_viewfinder)
        progress = findViewById(R.id.scan_progress)
        progressBar = findViewById(R.id.scan_progress_bar)
        progressText = findViewById(R.id.scan_progress_text)
        error = findViewById(R.id.scan_error)
    }

    private val endFlash = Runnable { viewfinder.isActivated = false }
    private val stallReset = Runnable { expireStalledScan() }

    // The error line says an animated scan stalled: the next part read takes that away
    private var stallShown = false

    /** Says under the camera why the last scan wasn't taken; nothing for an empty [message]. */
    fun showError(message: String) {
        stallShown = false
        error.showMessage(message)
    }

    /** Starts the camera and a new scan, in [scope], which is on the main thread. */
    fun start(scope: Scope) {
        stop()
        currentGeneration = session.invalidate()
        val queue = LatestSlot<Pair<Long, String>>()
        frames = queue
        loop = scope.launch {
            while (true) {
                val (frameGeneration, frame) = queue.take() ?: break
                val update = withContext(Dispatch.background) { session.receive(frame, frameGeneration) }
                // A reset on the main thread may have come after the decode returned: an update of
                // an ended scan never reaches the screen
                if (!session.isCurrent(frameGeneration)) continue
                when (update) {
                    is ScanSession.Update.Ignored -> {}
                    is ScanSession.Update.Progress -> {
                        if (stallShown) showError("")
                        flash()
                        showProgress(update.percent)
                        armStallTimeout()
                    }
                    is ScanSession.Update.Complete -> {
                        removeCallbacks(stallReset)
                        flash()
                        showProgress(0)
                        if (onScan(update.payload)) {
                            // Frames still queued belong to nothing
                            camera.stop()
                            break
                        }
                    }
                }
            }
        }
        camera.start()
    }

    /** Releases the camera and drops the scan so far off the main thread: whatever its frames hold is not kept. */
    fun stop() {
        removeCallbacks(stallReset)
        camera.stop()
        loop?.cancel()
        loop = null
        frames.close()
        currentGeneration = session.invalidate()
        Work.start { session.clearStale() }
        lastFrame = null
        showProgress(0)
    }

    /** The timer's end: the session decides whether the scan stalled; this only shows it, and says so. */
    private fun expireStalledScan() {
        if (!session.expireIfStalled()) return
        currentGeneration = session.currentGeneration()
        Work.start { session.clearStale() }
        lastFrame = null
        showProgress(0)
        showError(context.getString(R.string.scan_stalled))
        stallShown = true
    }

    private fun armStallTimeout() {
        removeCallbacks(stallReset)
        postDelayed(stallReset, ScanSession.DEFAULT_STALL_TIMEOUT_MS)
    }

    /** The progress of an animated QR, under the camera; nothing before its first part counts. */
    private fun showProgress(percent: Int) {
        progress.visibility = if (percent > 0) VISIBLE else GONE
        progressBar.progress = percent
        progressText.text = String.format(Locale.US, context.getString(R.string.scan_progress_percent), percent)
    }

    /** The viewfinder takes the accent colour for a moment: a frame was taken. */
    private fun flash() {
        viewfinder.removeCallbacks(endFlash)
        viewfinder.isActivated = true
        viewfinder.postDelayed(endFlash, 200)
    }
}
