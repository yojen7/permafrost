package com.gorunjinian.metrovault.core.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.delay
import com.gorunjinian.metrovault.core.ui.components.SecureOutlinedTextField
import kotlin.time.Duration.Companion.milliseconds

private const val MAX_NAME_LENGTH = 25

/**
 * Rename dialog for wallets and accounts: opens with the current name selected and the
 * keyboard up, caps the name at 25 characters, and returns it trimmed.
 */
@Composable
fun RenameDialog(
    title: String,
    label: String,
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    // Use TextFieldValue to control text selection
    var textFieldValue by remember {
        val initialText = currentName.take(MAX_NAME_LENGTH)
        mutableStateOf(TextFieldValue(initialText, TextRange(0, initialText.length)))
    }

    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    // Request focus and show keyboard when dialog appears
    LaunchedEffect(Unit) {
        delay(100.milliseconds) // Small delay to ensure dialog is fully composed
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End
            ) {
                SecureOutlinedTextField(
                    value = textFieldValue,
                    onValueChange = { newValue ->
                        if (newValue.text.length <= MAX_NAME_LENGTH) {
                            textFieldValue = newValue
                        }
                    },
                    label = { Text(label) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
                Text(
                    text = "${textFieldValue.text.length}/$MAX_NAME_LENGTH",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (textFieldValue.text.length >= MAX_NAME_LENGTH)
                        MaterialTheme.colorScheme.error
                    else
                        MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (textFieldValue.text.isNotBlank()) {
                        onConfirm(textFieldValue.text.trim())
                    }
                },
                enabled = textFieldValue.text.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
