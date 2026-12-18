package io.github.yojen7.permafrost.feature.transaction

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.qr.AnimatedQRResult
import io.github.yojen7.permafrost.core.qr.QRDensity
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.delay
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.ui.views.QrView
import io.github.yojen7.permafrost.core.ui.views.SegmentedControl
import io.github.yojen7.permafrost.feature.transaction.ScanPSBTViewModel.Stage
import java.util.Locale

/**
 * The signed transaction as a QR code for Sparrow: always `ur:crypto-psbt`, one frame or several.
 *
 * Several frames play at the QR's own pace, with previous, play/pause and next under it; stepping
 * works only while paused. A new QR (another density) starts at its first frame, and pausing
 * carries over to it. The view model owns which QR is drawn; the density control only asks.
 *
 * @param scope the screen's, on the main thread; the playback runs in it until [stop]
 */
class SignedView(
    context: Context,
    private val scope: Scope,
    onDensity: (QRDensity) -> Unit,
    onSignAnother: () -> Unit,
    onDone: () -> Unit,
) : FrameLayout(context) {

    private val error: TextView
    private val code: QrView
    private val drawing: View
    private val playback: View
    private val previous: ImageButton
    private val play: ImageButton
    private val next: ImageButton
    private val part: TextView
    private val density: SegmentedControl

    private var qr: AnimatedQRResult? = null
    private var frame = 0
    private var paused = false
    private var shownPaused: Boolean? = null
    private var playing: Job? = null
    private var rendering: Job? = null
    private var prefetching: Job? = null

    init {
        LayoutInflater.from(context).inflate(R.layout.sign_signed, this)
        error = findViewById(R.id.signed_error)
        code = findViewById(R.id.signed_qr)
        drawing = findViewById(R.id.signed_drawing)
        playback = findViewById(R.id.signed_playback)
        previous = findViewById(R.id.signed_previous)
        play = findViewById(R.id.signed_play)
        next = findViewById(R.id.signed_next)
        part = findViewById(R.id.signed_part)
        density = findViewById(R.id.signed_density)
        // While the parts play, the counter changes about twice a second. It tells accessibility
        // tools of a change only while paused: they would announce every part, and one that waits
        // for the screen to settle would wait for ever. Its text can be read at any time.
        part.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun sendAccessibilityEventUnchecked(host: View, event: AccessibilityEvent) {
                if (paused) super.sendAccessibilityEventUnchecked(host, event)
            }
        }
        density.setOptions(QRDensity.entries.map { it.displayName })
        density.onSelect = { onDensity(QRDensity.entries[it]) }
        previous.setOnClickListener { step(-1) }
        next.setOnClickListener { step(1) }
        play.setOnClickListener {
            paused = !paused
            restart()
            show()
        }
        findViewById<Button>(R.id.signed_another).setOnClickListener { onSignAnother() }
        findViewById<Button>(R.id.signed_done).setOnClickListener { onDone() }
    }

    /**
     * Shows [signed]. [drawn] is the density of the QR on display: a choice is kept only once its
     * QR is drawn, so the control and the QR never disagree.
     */
    fun update(signed: Stage.Signed, drawn: QRDensity) {
        error.text = signed.error
        error.visibility = if (signed.error.isEmpty()) GONE else VISIBLE
        // The ring takes the QR's place while it is drawn at another density
        drawing.visibility = if (signed.isDrawingQr) VISIBLE else GONE
        code.visibility = if (signed.isDrawingQr) INVISIBLE else VISIBLE
        density.selectedIndex = drawn.ordinal
        if (signed.qr !== qr) {
            qr?.clearCache()
            qr = signed.qr
            frame = 0
            restart()
        }
        show()
    }

    /** Ends the playback and cancels pending frame encoding; [update] with another QR starts again. */
    fun stop() {
        playing?.cancel()
        playing = null
        rendering?.cancel()
        rendering = null
        prefetching?.cancel()
        prefetching = null
        qr?.clearCache()
    }

    /** Plays the frames at the QR's pace, unless paused or there is only one. */
    private fun restart() {
        playing?.cancel()
        playing = null
        rendering?.cancel()
        rendering = null
        prefetching?.cancel()
        prefetching = null
        val result = qr ?: return
        if (paused || !result.isAnimated || result.totalParts < 2) return
        playing = scope.launch {
            while (true) {
                delay(result.recommendedFrameDelayMs)
                step(1)
            }
        }
    }

    private fun step(by: Int) {
        val count = qr?.totalParts ?: 0
        if (count > 0) frame = (frame + by + count) % count
        show()
    }

    private fun show() {
        val result = qr ?: return
        val targetFrame = frame
        val cached = result.cachedModules(targetFrame)
        if (cached != null) {
            rendering?.cancel()
            rendering = null
            draw(result, cached, targetFrame)
            prefetchNext(result, targetFrame)
        } else {
            rendering?.cancel()
            rendering = scope.launch {
                val modules = withContext(Dispatch.background) { result.modules(targetFrame) }
                if (qr === result && frame == targetFrame) {
                    draw(result, modules, targetFrame)
                    if (modules != null) prefetchNext(result, targetFrame)
                }
            }
        }
        playback.visibility = if (result.isAnimated) VISIBLE else GONE
        previous.isEnabled = paused
        next.isEnabled = paused
        if (paused != shownPaused) {
            shownPaused = paused
            play.setImageResource(if (paused) R.drawable.ic_play_arrow else R.drawable.ic_pause)
            play.contentDescription = context.getString(if (paused) R.string.signed_play else R.string.signed_pause)
        }
    }

    /**
     * Shows [modules] as frame [shown], and the part label with them, so the label never runs
     * ahead of the code. A frame that can't be drawn (null) blanks the code rather than leaving
     * the one before it under the new count.
     */
    private fun draw(result: AnimatedQRResult, modules: Array<BooleanArray>?, shown: Int) {
        code.setModules(modules, result.foregroundColor, result.backgroundColor)
        part.text = String.format(Locale.US, context.getString(R.string.signed_part), shown + 1, result.totalParts)
    }

    private fun prefetchNext(result: AnimatedQRResult, currentFrame: Int) {
        if (result.totalParts < 2) return
        val nextFrame = (currentFrame + 1) % result.totalParts
        if (result.cachedModules(nextFrame) != null) return
        prefetching?.cancel()
        prefetching = scope.launch {
            withContext(Dispatch.background) { result.modules(nextFrame) }
        }
    }
}
