package com.gorunjinian.metrovault.feature.auth

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.storage.UnsupportedReason
import com.gorunjinian.metrovault.core.ui.components.SecurePasswordTextField
import com.gorunjinian.metrovault.feature.auth.AuthViewModel.SetupStep
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** What setup says before any password: what the seed is tied to, and when it is lost. */
internal val SETUP_WARNING = listOf(
    "Your seed is locked to this device's secure element and to your screen lock.",
    "It is lost for good if you remove the screen lock, if the screen lock is reset without the old " +
        "one, if the system is downgraded, or on a factory reset. Changing your PIN or password " +
        "normally, or installing a system update, does not lose it.",
    "After a loss you restore from your paper seed. Do not continue without it."
)

/**
 * First-time setup: the warning, then the app password and, optionally, a decoy and a duress
 * password. This is the only place the decoy and duress passwords are ever set.
 */
@Composable
fun SetupPasswordScreen(
    viewModel: AuthViewModel = viewModel(),
    onPasswordSet: () -> Unit,
    onInterrupted: () -> Unit,
    onUnsupported: (UnsupportedReason) -> Unit,
    onReroute: () -> Unit
) {
    val uiState by viewModel.setupState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Setup asks for the camera, once the warning is read: no session is open yet, so the system's
    // dialog, which pauses the activity, locks nothing (the scanner never asks)
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(uiState.step) {
        if (uiState.step != SetupStep.PASSWORDS) return@LaunchedEffect
        // Only while the activity is resumed, so the dialog never pulls the app forward
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (viewModel.shouldAskForCamera(context)) cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is AuthViewModel.AuthEvent.SetupComplete -> onPasswordSet()
                is AuthViewModel.AuthEvent.SetupInterrupted -> onInterrupted()
                is AuthViewModel.AuthEvent.Unsupported -> onUnsupported(event.reason)
                is AuthViewModel.AuthEvent.Reroute -> onReroute()
                else -> {}
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                // Drawn edge to edge: the end of the form, Set Up, scrolls clear of the
                // navigation bar and the keyboard
                .navigationBarsPadding()
                .imePadding()
                .padding(24.dp)
                .padding(top = 48.dp),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_logo),
                contentDescription = "Permafrost Logo",
                modifier = Modifier.size(if (uiState.step == SetupStep.WARNING) 100.dp else 64.dp),
                tint = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (uiState.step == SetupStep.WARNING) {
                Text(
                    text = "Welcome to",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.Medium,
                        letterSpacing = (-0.5).sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = "Permafrost",
                style = MaterialTheme.typography.displayMedium.copy(
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-1).sp
                ),
                color = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(24.dp))

            when (uiState.step) {
                SetupStep.WARNING -> SetupWarning(onContinue = viewModel::confirmWarning)
                SetupStep.PASSWORDS -> SetupPasswords(viewModel, uiState)
            }
        }
        DebugBuildBanner(Modifier.align(Alignment.TopCenter).statusBarsPadding())
    }
}

@Composable
private fun SetupWarning(onContinue: () -> Unit) {
    AuthFormCard {
        Text(
            text = "Before you start",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))
        SETUP_WARNING.forEach { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = onContinue,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text(text = "I have my paper seed", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SetupPasswords(viewModel: AuthViewModel, uiState: AuthViewModel.SetupUiState) {
    val keyboardController = LocalSoftwareKeyboardController.current

    // Shake animation state for error feedback
    var triggerShake by remember { mutableStateOf(false) }
    val shakeOffset by animateFloatAsState(
        targetValue = if (triggerShake) 10f else 0f,
        animationSpec = spring(dampingRatio = 0.3f, stiffness = Spring.StiffnessHigh),
        label = "shakeAnimation"
    )
    LaunchedEffect(triggerShake) {
        if (triggerShake) {
            delay(100.milliseconds)
            triggerShake = false
        }
    }
    LaunchedEffect(uiState.errorMessage) {
        if (uiState.errorMessage.isNotEmpty()) triggerShake = true
    }
    val shake = Modifier.offset { IntOffset(shakeOffset.dp.roundToPx(), 0) }

    AuthFormCard {
        Text(
            text = "App password",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Use several random words. Someone who has this phone and its screen lock has " +
                "only this password left to guess.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))
        PasswordPair(viewModel.setupPasswordField, viewModel.setupConfirmField, "Password", shake, enabled = !uiState.isProcessing)

        Spacer(modifier = Modifier.height(20.dp))
        OptionalPassword(
            title = "Decoy password",
            description = "A second password that opens a separate, empty vault. It can only be set now.",
            checked = uiState.useDecoy,
            onCheckedChange = viewModel::setUseDecoy,
            enabled = !uiState.isProcessing
        ) {
            PasswordPair(viewModel.decoyPasswordField, viewModel.decoyConfirmField, "Decoy password", shake, enabled = !uiState.isProcessing)
        }

        Spacer(modifier = Modifier.height(16.dp))
        OptionalPassword(
            title = "Duress password",
            description = "A password that, typed at unlock, wipes everything, then opens as if it " +
                "were an ordinary password. It can only be set now.",
            checked = uiState.useDuress,
            onCheckedChange = viewModel::setUseDuress,
            enabled = !uiState.isProcessing
        ) {
            PasswordPair(viewModel.duressPasswordField, viewModel.duressConfirmField, "Duress password", shake, enabled = !uiState.isProcessing)
        }

        if (uiState.errorMessage.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = uiState.errorMessage,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "Next, the screen lock prompt appears once for each password.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = {
                keyboardController?.hide()
                viewModel.setupPassword()
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(16.dp),
            enabled = !uiState.isProcessing
        ) {
            if (uiState.isProcessing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_shield_lock),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Set Up", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun PasswordPair(
    password: TextFieldState,
    confirm: TextFieldState,
    label: String,
    shake: Modifier,
    enabled: Boolean
) {
    val confirmFocus = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    SecurePasswordTextField(
        state = password,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth().then(shake),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        onKeyboardAction = { confirmFocus.requestFocus() },
        enabled = enabled
    )
    Spacer(modifier = Modifier.height(8.dp))
    SecurePasswordTextField(
        state = confirm,
        label = { Text("Confirm ${label.replaceFirstChar { it.lowercase() }}") },
        modifier = Modifier.fillMaxWidth().focusRequester(confirmFocus).then(shake),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        onKeyboardAction = { keyboardController?.hide() },
        enabled = enabled
    )
}

@Composable
private fun OptionalPassword(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean,
    fields: @Composable () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
    if (checked) {
        Spacer(modifier = Modifier.height(8.dp))
        fields()
    }
}
