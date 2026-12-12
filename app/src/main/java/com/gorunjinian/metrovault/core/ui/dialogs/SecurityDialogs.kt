package com.gorunjinian.metrovault.core.ui.dialogs

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.gorunjinian.metrovault.core.ui.components.SecurePasswordTextField
import com.gorunjinian.metrovault.core.ui.components.rememberPasswordState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * AlertDialog for password work that must not be interrupted (it runs PBKDF2): while
 * [isLoading] the body is a spinner with [loadingText] (and [loadingDetail] below it), the
 * buttons are hidden, and the dialog can't be dismissed.
 */
@Composable
private fun BusyAlertDialog(
    title: String,
    isLoading: Boolean,
    loadingText: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmEnabled: Boolean = true,
    loadingDetail: String? = null,
    content: @Composable () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isLoading) onDismiss() },
        title = { Text(title) },
        text = {
            if (isLoading) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = loadingText,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (loadingDetail != null) {
                        Text(
                            text = loadingDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                content()
            }
        },
        confirmButton = {
            if (!isLoading) {
                TextButton(onClick = onConfirm, enabled = confirmEnabled) {
                    Text(confirmText)
                }
            }
        },
        dismissButton = {
            if (!isLoading) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}

@Composable
fun ChangePasswordDialog(
    title: String,
    isLoading: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    val oldPassword = rememberPasswordState()
    val newPassword = rememberPasswordState()
    val confirmPassword = rememberPasswordState()
    var errorMessage by remember { mutableStateOf("") }

    // Focus requesters for keyboard navigation
    val newPasswordFocusRequester = remember { FocusRequester() }
    val confirmPasswordFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    BusyAlertDialog(
        title = title,
        isLoading = isLoading,
        loadingText = "Changing password...",
        loadingDetail = "This may take a moment",
        confirmText = "Change",
        onConfirm = {
            val new = newPassword.text.toString()
            if (new.length < 8) {
                errorMessage = "New password must be at least 8 characters"
            } else if (new != confirmPassword.text.toString()) {
                errorMessage = "New passwords do not match"
            } else {
                onConfirm(oldPassword.text.toString(), new)
            }
        },
        onDismiss = onDismiss
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SecurePasswordTextField(
                state = oldPassword,
                label = { Text("Current Password") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                onKeyboardAction = { newPasswordFocusRequester.requestFocus() }
            )
            SecurePasswordTextField(
                state = newPassword,
                label = { Text("New Password") },
                modifier = Modifier.focusRequester(newPasswordFocusRequester),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                onKeyboardAction = { confirmPasswordFocusRequester.requestFocus() }
            )
            SecurePasswordTextField(
                state = confirmPassword,
                label = { Text("Confirm New Password") },
                modifier = Modifier.focusRequester(confirmPasswordFocusRequester),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = { keyboardController?.hide() }
            )
            if (errorMessage.isNotEmpty()) {
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

/**
 * Password confirmation for sensitive operations, with verification handled internally.
 *
 * Runs [check] (the open session's password check, PBKDF2: it must not run on Main) while
 * [ConfirmPasswordDialog]'s loading state is shown. It accepts only the open vault's password,
 * whichever vault that is.
 *
 * @param onVerified Called on Main after successful verification. The dialog stays on
 *   screen — the caller decides whether to dismiss it or start follow-up work.
 * @param isLoading Caller's post-verification work in progress (e.g. deleting wallets);
 *   OR-ed with the internal verification spinner.
 * @param errorMessage Caller's post-verification error to show in the dialog (verification
 *   failures are reported internally and take precedence).
 */
@Composable
fun VerifyPasswordDialog(
    check: suspend (String) -> Boolean,
    onDismiss: () -> Unit,
    onVerified: () -> Unit,
    isLoading: Boolean = false,
    errorMessage: String = ""
) {
    var isVerifying by remember { mutableStateOf(false) }
    var verifyError by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    ConfirmPasswordDialog(
        onDismiss = onDismiss,
        onConfirm = { password ->
            if (!isVerifying) {
                isVerifying = true
                verifyError = ""
                scope.launch {
                    val right = check(password)
                    isVerifying = false
                    if (right) {
                        onVerified()
                    } else {
                        verifyError = "Incorrect password"
                    }
                }
            }
        },
        isLoading = isVerifying || isLoading,
        errorMessage = verifyError.ifEmpty { errorMessage }
    )
}

/**
 * Generic password confirmation dialog for sensitive operations.
 * Prefer [VerifyPasswordDialog], which performs the verification itself off the main
 * thread; use this directly only when the caller needs the raw password.
 *
 * @param onDismiss Called when user cancels the dialog
 * @param onConfirm Called with the entered password when user confirms
 * @param title Dialog title
 * @param message Prompt shown above the password field
 * @param isLoading Show loading state (disables inputs and shows spinner)
 * @param errorMessage Error message to display (e.g., "Incorrect password")
 */
@Composable
fun ConfirmPasswordDialog(
    onDismiss: () -> Unit,
    onConfirm: (password: String) -> Unit,
    title: String = "Confirm Password",
    message: String = "Enter password to continue",
    isLoading: Boolean = false,
    errorMessage: String = ""
) {
    val password = rememberPasswordState()
    val keyboardController = LocalSoftwareKeyboardController.current

    BusyAlertDialog(
        title = title,
        isLoading = isLoading,
        loadingText = "Please wait...",
        confirmText = "Confirm",
        confirmEnabled = password.text.isNotEmpty(),
        onConfirm = { onConfirm(password.text.toString()) },
        onDismiss = onDismiss
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(message)
            SecurePasswordTextField(
                state = password,
                label = { Text("Password") },
                isError = errorMessage.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = {
                    keyboardController?.hide()
                    if (password.text.isNotEmpty()) onConfirm(password.text.toString())
                }
            )
            if (errorMessage.isNotEmpty()) {
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}
