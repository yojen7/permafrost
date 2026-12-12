package com.gorunjinian.metrovault.feature.auth

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.storage.UnsupportedReason
import com.gorunjinian.metrovault.core.ui.dialogs.WarningDialog

/** What the unsupported screen says for each [UnsupportedReason]. */
fun unsupportedReasonText(reason: UnsupportedReason): String = when (reason) {
    UnsupportedReason.NO_STRONGBOX ->
        "Permafrost keeps seeds only under a key in a StrongBox secure element, and this device " +
            "does not report one. There is no software fallback."
    UnsupportedReason.NO_SCREEN_LOCK ->
        "Set a screen lock (PIN or password) in the system settings, then open Permafrost again."
    UnsupportedReason.KEY_REFUSED -> "The secure element refused the key."
}

/**
 * Tells a resume that follows a pause from the resume that comes as a screen is first shown (a
 * lifecycle observer added to a resumed activity is told ON_RESUME at once).
 */
internal class ResumeAfterPause {
    private var paused = false

    fun onPause() {
        paused = true
    }

    /** Whether this resume follows a pause seen here. */
    fun onResume(): Boolean = paused.also { paused = false }
}

/**
 * In place of setup when this device can't hold a vault. There is no way forward from here, and the
 * screen stays until the user leaves the app and comes back: [onResumed] runs only for a resume
 * after a pause, not as the screen is shown. The status can't know of a key the secure element
 * refused, so asking it at once would send the app straight back to setup, the reason unread.
 */
@Composable
fun UnsupportedScreen(reason: UnsupportedReason, onResumed: () -> Unit) {
    val resumes = remember { ResumeAfterPause() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumes.onPause() }
    // Coming back with a screen lock set, say, the reason may be gone
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (resumes.onResume()) onResumed() }
    MessageScreen(title = "This device can't run Permafrost.", lines = listOf(unsupportedReasonText(reason)))
}

/** What "Start over" asks before it erases: the same whatever vaults existed. */
const val START_OVER_TITLE = "Erase the stored wallet?"
const val START_OVER_TEXT = "Start over erases the stored wallet from this device for good. " +
    "It can then be restored only from your paper seed."

/**
 * The vault's key is gone, whatever vaults existed. "Start over" asks first, then wipes what is left
 * (only if the key is still found lost).
 */
@Composable
fun KeyLostScreen(onStartOver: () -> Unit) {
    var started by remember { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    MessageScreen(
        title = "The stored wallet can't be opened any more.",
        lines = listOf(
            "The key that protected it is gone. This happens when the screen lock was removed or " +
                "reset, the system was downgraded, or the device was reset. Nothing on this device " +
                "can recover it.",
            "Restore from your paper seed."
        ),
        action = "Start over",
        actionEnabled = !started,
        onAction = { confirming = true }
    )
    if (confirming && !started) {
        WarningDialog(
            title = START_OVER_TITLE,
            message = START_OVER_TEXT,
            confirmLabel = "Erase",
            onConfirm = {
                confirming = false
                started = true
                onStartOver()
            },
            onDismiss = { confirming = false }
        )
    }
}

@Composable
private fun MessageScreen(
    title: String,
    lines: List<String>,
    action: String? = null,
    actionEnabled: Boolean = true,
    onAction: () -> Unit = {}
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(24.dp)
                .padding(top = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_logo),
                contentDescription = "Permafrost Logo",
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(32.dp))
            AuthFormCard {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(16.dp))
                lines.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                    )
                }
                if (action != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onAction,
                        enabled = actionEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(text = action, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        DebugBuildBanner(Modifier.align(Alignment.TopCenter).statusBarsPadding())
    }
}
