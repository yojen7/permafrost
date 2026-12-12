package com.gorunjinian.metrovault.feature.scan.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.gorunjinian.metrovault.core.qr.QrScannerView
import com.gorunjinian.metrovault.domain.service.scan.ScannedPayload
import com.gorunjinian.metrovault.domain.service.scan.ScanSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

/** What the scanner says when the camera is not allowed, and how to allow it. */
const val CAMERA_OFF_TITLE = "Camera access is off"
const val CAMERA_OFF_TEXT =
    "To scan a transaction, allow the camera for Permafrost in the system settings: Settings, Apps, " +
        "Permafrost, Permissions, Camera. Leaving the app locks it; unlock again when you are back."

/**
 * The camera scanner behind Sign PSBT. It owns the camera lifecycle, joins animated QRs, shows
 * their progress, and hands over each finished scan already classified; a screen only decides what
 * to do with the payload.
 *
 * It never asks for the camera permission: the system's dialog pauses the activity, and a pause
 * locks the app and ends the session. Setup and the unlock screen ask for it, while no session is
 * open; without it this says so, and how to allow it.
 *
 * The camera runs while this is in the composition: show it to scan, remove it to stop.
 *
 * @param onScan Called on the main thread with each finished scan. Return true to accept it, which
 *   stops the camera, or false to keep scanning (say why in [errorMessage] or elsewhere on screen).
 * @param errorMessage Shown below the camera when not empty
 */
@Composable
fun ScannerView(
    onScan: (ScannedPayload) -> Boolean,
    modifier: Modifier = Modifier,
    errorMessage: String = ""
) {
    val context = LocalContext.current
    val hasCameraPermission = remember {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    if (hasCameraPermission) {
        Column(modifier = modifier) {
            CameraPreview(
                onScan = onScan,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )

            if (errorMessage.isNotEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = errorMessage,
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = CAMERA_OFF_TITLE,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = CAMERA_OFF_TEXT,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun CameraPreview(
    onScan: (ScannedPayload) -> Boolean,
    modifier: Modifier = Modifier
) {
    // The frame loop below runs once; read the latest handler through state.
    val currentOnScan by rememberUpdatedState(onScan)

    val session = remember { ScanSession() }
    // The camera reports codes on the main thread, where joining a frame (fountain codes) could
    // stall the UI, so they go to the loop below. Only the newest waits: one the loop has no time
    // for is dropped, and an animated code shows it again.
    val frames = remember { Channel<String>(Channel.CONFLATED) }

    var scannerView by remember { mutableStateOf<QrScannerView?>(null) }
    var isResumed by remember { mutableStateOf(false) }
    var accepted by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<ScanSession.Update.Progress?>(null) }
    var frameJustCaptured by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        for (frame in frames) {
            // Frames still queued when a scan is accepted belong to nothing.
            if (accepted) continue
            val update = withContext(Dispatchers.Default) { session.receive(frame) }
            when (update) {
                is ScanSession.Update.Ignored -> {}
                is ScanSession.Update.Progress -> {
                    frameJustCaptured = true
                    progress = update
                }
                is ScanSession.Update.Complete -> {
                    frameJustCaptured = true
                    progress = null
                    accepted = currentOnScan(update.payload)
                }
            }
        }
    }

    LaunchedEffect(frameJustCaptured) {
        if (frameJustCaptured) {
            delay(200.milliseconds)
            frameJustCaptured = false
        }
    }

    // The camera runs only while the view exists, the screen is resumed and no scan is accepted
    LaunchedEffect(scannerView, isResumed, accepted) {
        val view = scannerView ?: return@LaunchedEffect
        if (isResumed && !accepted) view.start() else view.stop()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                    // Release the camera now rather than on the next recomposition.
                    scannerView?.stop()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            scannerView?.stop()
            // Drops any frame still queued; whatever it holds is not kept.
            frames.cancel()
            session.reset()
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = { context ->
                var lastFrame: String? = null
                QrScannerView(context) { text ->
                    // The camera decodes the code it is held at many times over.
                    if (text != lastFrame) {
                        lastFrame = text
                        frames.trySend(text)
                    }
                }.also { scannerView = it }
            },
            modifier = Modifier.fillMaxSize()
        )

        val viewfinderColor by animateColorAsState(
            targetValue = if (frameJustCaptured) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
            } else {
                MaterialTheme.colorScheme.surface.copy(alpha = 0.1f)
            },
            animationSpec = tween(150),
            label = "scanFlash"
        )
        Card(
            modifier = Modifier
                .align(Alignment.Center)
                .size(250.dp),
            colors = CardDefaults.cardColors(containerColor = viewfinderColor)
        ) {}

        progress?.takeIf { it.percent > 0 }?.let {
            ScanProgressCard(
                progress = it,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(16.dp)
            )
        }
    }
}

/** Progress of an animated QR, floating over the camera. */
@Composable
private fun ScanProgressCard(
    progress: ScanSession.Update.Progress,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Scanning Animated QR",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { progress.percent / 100f },
                modifier = Modifier
                    .width(200.dp)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = progress.label,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
