package io.github.yojen7.permafrost.feature.transaction

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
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
 * @param onScan Called on the main thread with each finished scan. Return null to accept it, which
 *   stops the camera, or why not: that is shown, and the camera keeps scanning
 */
class ScannerHost(
    context: Context,
    onCameraUnavailable: () -> Unit,
    private val onScan: (ScannedPayload) -> String?,
) : FrameLayout(context) {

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
    private val heading: TextView
    private val percent: TextView
    private val progress: ProgressBar
    private val error: TextView
    private val hint: TextView

    init {
        LayoutInflater.from(context).inflate(R.layout.sign_scan, this)
        findViewById<FrameLayout>(R.id.scan_preview).addView(camera, 0)
        viewfinder = findViewById(R.id.scan_viewfinder)
        heading = findViewById(R.id.scan_heading)
        percent = findViewById(R.id.scan_percent)
        progress = findViewById(R.id.scan_progress)
        error = findViewById(R.id.scan_error)
        hint = findViewById(R.id.scan_hint)
        showProgress(0)
    }

    private val endFlash = Runnable { viewfinder.isActivated = false }
    private val stallReset = Runnable { expireStalledScan() }

    /** Says under the camera why the last scan wasn't taken; nothing for an empty [message]. */
    fun showError(message: String) = error.showMessage(message)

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
                        flash()
                        showProgress(update.percent)
                        armStallTimeout()
                    }
                    is ScanSession.Update.Complete -> {
                        removeCallbacks(stallReset)
                        flash()
                        showProgress(0)
                        val refused = onScan(update.payload)
                        if (refused == null) {
                            // Frames still queued belong to nothing
                            camera.stop()
                            break
                        }
                        // It stays while the next code is read: an animated one goes round, and starts again at once
                        showError(refused)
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
        showProgress(progress.progress, lost = true)
        showError("")
    }

    private fun armStallTimeout() {
        removeCallbacks(stallReset)
        postDelayed(stallReset, ScanSession.DEFAULT_STALL_TIMEOUT_MS)
    }

    /**
     * How far an animated QR is read; ready for one at 0. One that is [lost], as no more of it was
     * read, keeps its number, in grey, until the next part is.
     */
    private fun showProgress(read: Int, lost: Boolean = false) {
        val title = context.getString(if (lost) R.string.scan_lost else if (read > 0) R.string.scan_reading else R.string.scan_ready)
        // Announced by a screen reader each time it is set
        if (heading.text != title) heading.text = title
        heading.setTextColor(context.getColor(if (lost) R.color.danger else R.color.text_primary))
        percent.text = if (read > 0) String.format(Locale.US, context.getString(R.string.scan_progress_percent), read) else ""
        percent.setTextColor(context.getColor(if (lost) R.color.text_secondary else R.color.text_primary))
        progress.visibility = if (read > 0) VISIBLE else GONE
        progress.progress = read
        progress.progressTintList = if (lost) context.getColorStateList(R.color.outline) else null
        hint.setText(if (lost) R.string.scan_lost_hint else R.string.scan_hint)
    }

    /** The viewfinder takes the accent colour for a moment: a frame was taken. */
    private fun flash() {
        viewfinder.removeCallbacks(endFlash)
        viewfinder.isActivated = true
        viewfinder.postDelayed(endFlash, 200)
    }
}

/**
 * Over the camera's picture: all of it is darkened but a square to hold the code in, whose outline takes
 * the accent colour while the view is activated.
 */
class Viewfinder(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val shade = Path().apply { fillType = Path.FillType.EVEN_ODD }
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.shade) }
    private val outline = Path()
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.getDimension(R.dimen.stroke_focus)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        // The outline is outside the square, and all of it is in sight on a small screen too
        val gap = 4.5f * density
        val room = 2 * (gap + outlinePaint.strokeWidth)
        val half = minOf(resources.getDimension(R.dimen.viewfinder), width - room, height - room) / 2
        val x = width / 2f
        // A little above the middle
        val y = maxOf(height * 0.45f, (half + room / 2))
        val radius = 28 * density
        // Not rewind(), which forgets the fill type
        shade.reset()
        shade.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        shade.addRoundRect(x - half, y - half, x + half, y + half, radius, radius, Path.Direction.CW)
        val far = half + gap
        outline.reset()
        outline.addRoundRect(x - far, y - far, x + far, y + far, radius + gap, radius + gap, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(shade, shadePaint)
        outlinePaint.color = context.getColor(if (isActivated) R.color.accent else R.color.text_primary)
        canvas.drawPath(outline, outlinePaint)
    }
}
