package com.gorunjinian.metrovault.feature.auth

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.gorunjinian.metrovault.BuildConfig
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.ui.components.SecurePasswordTextField
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun UnlockScreen(
    viewModel: AuthViewModel = viewModel(),
    onUnlockSuccess: () -> Unit,
    onDataWiped: () -> Unit,
    onKeyLost: () -> Unit,
    onReroute: () -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val context = LocalContext.current

    // Asked here, before any session is open: the system's dialog pauses the activity, which would
    // lock an open session (the scanner never asks). Only once the activity is resumed: a lock by
    // Home brings this screen up in the background, and the dialog must not pull the app forward
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (viewModel.shouldAskForCamera(context)) cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    // Collect state from ViewModel
    val uiState by viewModel.unlockState.collectAsStateWithLifecycle()

    // Shake animation state for error feedback
    var triggerShake by remember { mutableStateOf(false) }
    val shakeOffset by animateFloatAsState(
        targetValue = if (triggerShake) 10f else 0f,
        animationSpec = spring(
            dampingRatio = 0.3f,
            stiffness = Spring.StiffnessHigh
        ),
        label = "shakeAnimation"
    )

    // Reset shake after animation
    LaunchedEffect(triggerShake) {
        if (triggerShake) {
            delay(100.milliseconds)
            triggerShake = false
        }
    }

    // Trigger shake when error message appears
    LaunchedEffect(uiState.errorMessage) {
        if (uiState.errorMessage.isNotEmpty()) {
            triggerShake = true
        }
    }

    // Handle events from ViewModel
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is AuthViewModel.AuthEvent.UnlockSuccess -> onUnlockSuccess()
                is AuthViewModel.AuthEvent.DataWiped -> onDataWiped()
                is AuthViewModel.AuthEvent.KeyLost -> onKeyLost()
                is AuthViewModel.AuthEvent.Reroute -> onReroute()
                else -> {}
            }
        }
    }


    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .padding(top = 48.dp),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // App Logo
            Icon(
                painter = painterResource(R.drawable.ic_logo),
                contentDescription = "Permafrost Logo",
                modifier = Modifier.size(100.dp),
                tint = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(16.dp))

            // App Title with enhanced typography
            Text(
                text = "Permafrost",
                style = MaterialTheme.typography.displayMedium.copy(
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-1).sp
                ),
                color = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Enter your password to unlock",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(40.dp))

            // Card container for the login form
            AuthFormCard {
                if (uiState.isAuthenticating) {
                    Column(

                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(48.dp),
                            color = MaterialTheme.colorScheme.primary
                        )

                        Text(
                            text = "Authenticating...",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!uiState.isAuthenticating) {
                    // Password field with shake animation
                    SecurePasswordTextField(
                        state = viewModel.unlockPasswordField,
                        label = { Text("Password") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset { IntOffset(shakeOffset.dp.roundToPx(), 0) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        onKeyboardAction = {
                            keyboardController?.hide()
                            viewModel.unlockWithPassword()
                        }
                    )

                    if (uiState.errorMessage.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = uiState.errorMessage,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // Enhanced unlock button
                    Button(
                        onClick = {
                            keyboardController?.hide()
                            viewModel.unlockWithPassword()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lock),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Unlock",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

        }

        DebugBuildBanner(Modifier.align(Alignment.TopCenter).statusBarsPadding())

        // App version pinned to the bottom of the screen
        Text(
            text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        )
    }
}
