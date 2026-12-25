package io.github.yojen7.permafrost.feature.transaction

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.ui.views.SECOND_TAP_MS
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.feature.transaction.ScanPSBTViewModel.Stage
import io.github.yojen7.permafrost.feature.wallet.details.accountInUse
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/**
 * Sign: scan a transaction (a PSBT, in any supported QR format), review it, sign it, and show the
 * result as a QR again. [ScannerHost] does the scanning and [ScanPSBTViewModel] the rest; this
 * shows the stage it is at, under one top bar that names the account in use: the camera, the
 * transaction being read, the review ([ReviewView]), why it won't be signed ([RefusalView]) or the
 * signed QR ([SignedView]).
 *
 * Back leaves the screen from any stage; whatever was scanned or signed goes with it.
 */
class SignScreen(
    application: Application,
    private val wallet: Wallet,
    private val onBack: () -> Unit,
) : Screen(Route.SCAN_PSBT) {

    private val viewModel = ScanPSBTViewModel(application)
    private val scope = Scope(Dispatch.mainImmediate)
    private var following: Job? = null

    private lateinit var topBar: TopBar
    private lateinit var body: FrameLayout

    // What the body shows, and for what: a stage's class, with the PSBT for a review; or a refusal
    private var content: View? = null
    private var contentKey: Any? = null

    // A second quick tap on what was here is none on what took its place: "Go back" is where Sign was
    private var quietUntil = 0L

    // The camera couldn't be opened: the scanner's place says so, for as long as the screen lasts
    private var cameraUnavailable = false

    override fun createView(context: Context): View {
        topBar = TopBar(context).also {
            it.onBack = onBack
            it.label = accountInUse(context, wallet)
        }
        body = object : FrameLayout(context) {
            override fun dispatchTouchEvent(event: MotionEvent) = event.downTime < quietUntil || super.dispatchTouchEvent(event)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(topBar)
            addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            padForSystemBars()
        }
    }

    override fun onShow() {
        following = scope.launch { viewModel.uiState.collect { show(it) } }
    }

    /** The camera and the playback stop with the screen; a pause removes it altogether. */
    override fun onHide() {
        following?.cancel()
        clear()
    }

    override fun onRemoved() {
        viewModel.close()
        scope.cancel()
    }

    private fun show(state: ScanPSBTViewModel.UiState) {
        val context = body.context
        when (val stage = state.stage) {
            is Stage.Scanning -> if (cameraUnavailable) {
                content(CAMERA_UNAVAILABLE, R.string.sign_title) {
                    message(context, R.string.camera_unavailable_text, title = R.string.camera_unavailable_title)
                }
            } else if (hasCamera(context)) {
                val scanner = content(Stage.Scanning::class, R.string.sign_title) {
                    ScannerHost(context, ::onCameraUnavailable, viewModel::onScan)
                }
                // The camera runs for as long as this stage lasts: also after a scan that was taken
                // and then couldn't be read
                if (!scanner.isScanning) scanner.start(scope)
                scanner.showError(stage.error)
            } else {
                content(Stage.Scanning::class, R.string.sign_title) {
                    message(context, R.string.camera_off_text, title = R.string.camera_off_title)
                }
            }

            Stage.Parsing -> content(Stage.Parsing::class, R.string.sign_title) {
                message(context, R.string.scan_parsing, busy = true)
            }

            // Also when a signature didn't verify: the review gives way to the refusal
            is Stage.Reviewing -> if (stage.refusal != null) {
                content(stage.refusal, R.string.refusal_title) { RefusalView(context, stage, stage.refusal, topBar, onBack) }
            } else {
                content(Stage.Reviewing::class to stage.psbt, R.string.review_title) {
                    ReviewView(context, stage, onSign = viewModel::sign, onCancel = viewModel::scanAgain)
                }.update(stage)
            }

            is Stage.Signed -> content(Stage.Signed::class, R.string.signed_title) {
                SignedView(context, scope, viewModel::setDensity, onSignAnother = viewModel::scanAgain, onDone = onBack)
            }.update(stage, state.density)
        }
    }

    /** The scanner's camera couldn't be opened: its place says so, as it does without the permission. */
    private fun onCameraUnavailable() {
        cameraUnavailable = true
        if (following?.isActive == true) show(viewModel.uiState.value)
    }

    /** The body's view for [key]: the one on display when it was made for [key], else a new one. */
    @Suppress("UNCHECKED_CAST")
    private fun <V : View> content(key: Any, title: Int, make: () -> V): V {
        if (key == contentKey) return content as V
        clear()
        topBar.title = body.context.getString(title)
        quietUntil = SystemClock.uptimeMillis() + SECOND_TAP_MS
        return make().also {
            body.addView(it)
            content = it
            contentKey = key
        }
    }

    /** Empties the body: the camera is released and the playback ends. */
    private fun clear() {
        (content as? ScannerHost)?.stop()
        (content as? SignedView)?.stop()
        body.removeAllViews()
        content = null
        contentKey = null
    }

    /**
     * The scanner never asks for the camera: the system's dialog would pause the activity, and a
     * pause ends the session. Setup and Unlock ask; without it this says how to allow it.
     */
    private fun hasCamera(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private companion object {
        /** The body's key for the message shown in the scanner's place when the camera can't be opened. */
        const val CAMERA_UNAVAILABLE = "camera unavailable"
    }

    /** A line in the middle of the body, under a [title] or the progress ring ([busy]). */
    private fun message(context: Context, text: Int, title: Int? = null, busy: Boolean = false): View =
        LayoutInflater.from(context).inflate(R.layout.sign_message, body, false).apply {
            findViewById<TextView>(R.id.message_text).setText(text)
            if (busy) findViewById<View>(R.id.message_progress).visibility = View.VISIBLE
            if (title != null) {
                findViewById<TextView>(R.id.message_title).apply {
                    setText(title)
                    visibility = View.VISIBLE
                }
            }
        }
}
