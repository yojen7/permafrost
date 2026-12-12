package com.gorunjinian.metrovault.feature.settings

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.storage.ChangeResult
import com.gorunjinian.metrovault.core.storage.Vault
import com.gorunjinian.metrovault.core.ui.components.MetroTopBar
import com.gorunjinian.metrovault.core.ui.components.SettingsInfoCard
import com.gorunjinian.metrovault.core.ui.components.SettingsItem
import com.gorunjinian.metrovault.core.ui.dialogs.ChangePasswordDialog
import com.gorunjinian.metrovault.core.util.KeepAwake
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.domain.Wallet
import kotlinx.coroutines.launch

/** The rows of the Security screen. */
enum class SecurityRow { CHANGE_PASSWORD, KEEP_SCREEN_ON }

/**
 * The Security screen's rows: the same in every session. They depend on nothing, so they can't
 * show which vault is open.
 */
fun securityRows(): List<SecurityRow> = listOf(SecurityRow.CHANGE_PASSWORD, SecurityRow.KEEP_SCREEN_ON)

/** The Security screen's info card, the same in every session. */
const val SECURITY_INFO =
    "Change the password that opens Permafrost, and choose how long the screen stays on while " +
        "the app is unlocked. Each unlock also asks for this device's screen lock."

/** What a password change tells the user, by result; null when it worked. */
fun changePasswordMessage(result: ChangeResult): String? = when (result) {
    ChangeResult.Changed -> null
    ChangeResult.WrongPassword -> "Current password is incorrect"
    ChangeResult.Unavailable -> Vault.PASSWORD_UNAVAILABLE
    ChangeResult.Cancelled -> "Cancelled. The password was not changed"
    ChangeResult.LockedOut -> "Too many wrong screen lock attempts. Try again later"
    ChangeResult.Failed -> "Password change failed — no data was modified"
}

@Composable
fun SecuritySettingsScreen(
    wallet: Wallet,
    userPreferencesRepository: UserPreferencesRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var isChangingPassword by remember { mutableStateOf(false) }
    var showKeepAwakeDialog by remember { mutableStateOf(false) }
    val keepAwakeMinutes by userPreferencesRepository.keepAwakeMinutes.collectAsState()

    Scaffold(
        topBar = {
            MetroTopBar(
                title = "Security",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            for (row in securityRows()) {
                when (row) {
                    SecurityRow.CHANGE_PASSWORD -> SettingsItem(
                        icon = R.drawable.ic_lock,
                        title = "Change Password",
                        description = "Update the password that opens the app",
                        onClick = { showChangePasswordDialog = true }
                    )
                    // How long the screen stays on without a touch while unlocked
                    SecurityRow.KEEP_SCREEN_ON -> SettingsItem(
                        icon = R.drawable.ic_lock,
                        title = "Keep Screen On",
                        description = "While unlocked, for ${KeepAwake.label(keepAwakeMinutes)} after the last touch",
                        onClick = { showKeepAwakeDialog = true }
                    )
                }
            }

            SettingsInfoCard(
                icon = R.drawable.ic_shield_lock,
                title = "Security Settings",
                description = SECURITY_INFO
            )
        }
    }

    if (showChangePasswordDialog) {
        ChangePasswordDialog(
            title = "Change Password",
            isLoading = isChangingPassword,
            onDismiss = { showChangePasswordDialog = false },
            onConfirm = { old, new ->
                scope.launch {
                    isChangingPassword = true
                    val message = changePasswordMessage(wallet.changePassword(old, new))
                    isChangingPassword = false
                    if (message == null) {
                        showChangePasswordDialog = false
                        Toast.makeText(context, "Password changed", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    if (showKeepAwakeDialog) {
        AlertDialog(
            onDismissRequest = { showKeepAwakeDialog = false },
            title = { Text("Keep Screen On") },
            text = {
                Column {
                    Text(
                        text = "While the app is unlocked, the screen stays on until this long " +
                            "passes without a touch. Leaving the app locks it.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    KeepAwake.PRESETS.forEach { minutes ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    userPreferencesRepository.setKeepAwakeMinutes(minutes)
                                    showKeepAwakeDialog = false
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = minutes == keepAwakeMinutes, onClick = null)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(KeepAwake.label(minutes))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showKeepAwakeDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
