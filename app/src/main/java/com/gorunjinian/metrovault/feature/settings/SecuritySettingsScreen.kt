package com.gorunjinian.metrovault.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.ui.components.MetroTopBar
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.gorunjinian.metrovault.core.storage.SecureStorage
import com.gorunjinian.metrovault.core.ui.components.SettingsInfoCard
import com.gorunjinian.metrovault.core.ui.components.SettingsItem
import com.gorunjinian.metrovault.core.util.KeepAwake
import com.gorunjinian.metrovault.core.ui.dialogs.AddDecoyPasswordDialog
import com.gorunjinian.metrovault.core.ui.dialogs.ChangePasswordDialog
import com.gorunjinian.metrovault.core.ui.dialogs.SetDuressPasswordDialog
import com.gorunjinian.metrovault.core.ui.dialogs.WarningDialog
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.domain.Wallet


@Composable
fun SecuritySettingsScreen(
    wallet: Wallet,
    secureStorage: SecureStorage,
    userPreferencesRepository: UserPreferencesRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val wipeOnFailedAttempts by userPreferencesRepository.wipeOnFailedAttempts.collectAsState()

    var showDecoyDialog by remember { mutableStateOf(false) }
    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var showChangeDecoyPasswordDialog by remember { mutableStateOf(false) }
    var isChangingPassword by remember { mutableStateOf(false) }
    var isChangingDecoyPassword by remember { mutableStateOf(false) }
    var showWipeConfirmDialog by remember { mutableStateOf(false) }
    var showKeepAwakeDialog by remember { mutableStateOf(false) }
    val keepAwakeMinutes by userPreferencesRepository.keepAwakeMinutes.collectAsState()
    var isSavingDecoyPassword by remember { mutableStateOf(false) }
    var decoyPasswordError by remember { mutableStateOf("") }
    var showDuressDialog by remember { mutableStateOf(false) }
    var showRemoveDuressDialog by remember { mutableStateOf(false) }
    var isSavingDuressPassword by remember { mutableStateOf(false) }
    var duressPasswordError by remember { mutableStateOf("") }

    var hasDecoyPassword by remember { mutableStateOf(false) }
    var hasDuressPassword by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val (decoySet, duressSet) = withContext(kotlinx.coroutines.Dispatchers.IO) {
            secureStorage.hasDecoyPassword() to secureStorage.hasDuressPassword()
        }
        hasDecoyPassword = decoySet
        hasDuressPassword = duressSet    }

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
            // Change Password
            if (wallet.isDecoyMode) {
                SettingsItem(
                    icon = R.drawable.ic_lock,
                    title = "Change Password",
                    description = "Update your access password",
                    onClick = { showChangeDecoyPasswordDialog = true }
                )
            } else {
                SettingsItem(
                    icon = R.drawable.ic_lock,
                    title = "Change Main Password",
                    description = "Update your primary access password",
                    onClick = { showChangePasswordDialog = true }
                )
            }

            // Decoy Password - Only visible in Main Mode
            if (!wallet.isDecoyMode) {
                if (hasDecoyPassword) {
                    SettingsItem(
                        icon = R.drawable.ic_decoy,
                        title = "Change Decoy Password",
                        description = "Update your secondary password",
                        onClick = { showChangeDecoyPasswordDialog = true }
                    )
                } else {
                    SettingsItem(
                        icon = R.drawable.ic_decoy,
                        title = "Add Decoy Password",
                        description = "Set a secondary password for plausible deniability",
                        onClick = { showDecoyDialog = true }
                    )
                }
            }

            // Duress Password - Only visible in Main Mode. Destructive, so it
            // sits next to the wipe-on-failed-login row and shares its error tint.
            if (!wallet.isDecoyMode) {
                if (hasDuressPassword) {
                    SettingsItem(
                        icon = R.drawable.ic_security,
                        title = "Change Duress Password",
                        description = "Update the password that wipes all data",
                        onClick = {
                            duressPasswordError = ""
                            showDuressDialog = true
                        },
                        iconTint = MaterialTheme.colorScheme.error
                    )
                    SettingsItem(
                        icon = R.drawable.ic_security,
                        title = "Remove Duress Password",
                        description = "Entering it will no longer wipe your data",
                        onClick = { showRemoveDuressDialog = true },
                        iconTint = MaterialTheme.colorScheme.error
                    )
                } else {
                    SettingsItem(
                        icon = R.drawable.ic_security,
                        title = "Add Duress Password",
                        description = "Wipe all data when this password is entered at unlock",
                        onClick = {
                            duressPasswordError = ""
                            showDuressDialog = true
                        },
                        iconTint = MaterialTheme.colorScheme.error
                    )
                }
            }

            // How long the screen stays on without a touch while unlocked
            SettingsItem(
                icon = R.drawable.ic_lock,
                title = "Keep Screen On",
                description = "While unlocked, for ${KeepAwake.label(keepAwakeMinutes)} after the last touch",
                onClick = { showKeepAwakeDialog = true }
            )

            // Wipe on Failed Attempts Toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete_forever),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "Wipe Data on Failed Login",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Wipe all data after 4 wrong passwords",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = wipeOnFailedAttempts,
                    onCheckedChange = { enabled ->
                        if (enabled) {
                            showWipeConfirmDialog = true
                        } else {
                            userPreferencesRepository.setWipeOnFailedAttempts(false)
                        }
                    }
                )
            }

            // Info Card after content
            SettingsInfoCard(
                icon = R.drawable.ic_shield_lock,
                title = "Security Settings",
                description = "Manage access controls and authentication methods to protect your wallets. Configure passwords and advanced security features like decoy passwords for plausible deniability or a duress password that wipes the app."
            )
        }
    }

    // Wipe confirmation dialog
    if (showWipeConfirmDialog) {
        WarningDialog(
            title = "Enable Data Wipe?",
            confirmLabel = "Enable",
            onConfirm = {
                userPreferencesRepository.setWipeOnFailedAttempts(true)
                showWipeConfirmDialog = false
            },
            onDismiss = { showWipeConfirmDialog = false }
        ) {
            Text(
                "This is a destructive security feature.",
                color = MaterialTheme.colorScheme.error
            )
            Text("If someone enters the wrong password 4 times in a row, ALL app data will be permanently deleted:")
            Text("• All wallets")
            Text("• All passwords")
            Text("• All settings")
            Text(
                "This cannot be undone. Make sure you have backups of your seed phrases!",
                color = MaterialTheme.colorScheme.error
            )
        }
    }

    // Decoy password dialog
    if (showDecoyDialog) {
        AddDecoyPasswordDialog(
            isLoading = isSavingDecoyPassword,
            errorMessage = decoyPasswordError,
            onDismiss = {
                showDecoyDialog = false
                decoyPasswordError = ""
            },
            onConfirm = { password ->
                scope.launch {
                    isSavingDecoyPassword = true
                    decoyPasswordError = ""
                    val (success, error) = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        secureStorage.setDecoyPassword(password)
                    }
                    isSavingDecoyPassword = false
                    if (success) {
                        hasDecoyPassword = true
                        showDecoyDialog = false
                    } else {
                        decoyPasswordError = error ?: "Failed to save decoy password"
                    }
                }
            }
        )
    }

    // Duress password dialog (add and change)
    if (showDuressDialog) {
        SetDuressPasswordDialog(
            isChange = hasDuressPassword,
            isLoading = isSavingDuressPassword,
            errorMessage = duressPasswordError,
            onDismiss = {
                showDuressDialog = false
                duressPasswordError = ""
            },
            onConfirm = { password ->
                scope.launch {
                    isSavingDuressPassword = true
                    duressPasswordError = ""
                    val (success, error) = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        secureStorage.setDuressPassword(password)
                    }
                    isSavingDuressPassword = false
                    if (success) {
                        val wasChange = hasDuressPassword
                        hasDuressPassword = true
                        showDuressDialog = false
                        android.widget.Toast.makeText(
                            context,
                            if (wasChange) "Duress password changed" else "Duress password set",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        duressPasswordError = error ?: "Failed to save duress password"
                    }
                }
            }
        )
    }

    // Remove duress password confirmation
    if (showRemoveDuressDialog) {
        WarningDialog(
            title = "Remove Duress Password?",
            message = "Entering it on the unlock screen will no longer wipe your data. You can set a new one at any time.",
            confirmLabel = "Remove",
            onConfirm = {
                scope.launch {
                    val removed = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        secureStorage.removeDuressPassword()
                    }
                    showRemoveDuressDialog = false
                    if (removed) {
                        hasDuressPassword = false
                        android.widget.Toast.makeText(
                            context,
                            "Duress password removed",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        android.widget.Toast.makeText(
                            context,
                            "Failed to remove duress password",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            },
            onDismiss = { showRemoveDuressDialog = false }
        )
    }

    // Change main password dialog
    if (showChangePasswordDialog) {
        ChangePasswordDialog(
            title = "Change Main Password",
            isLoading = isChangingPassword,
            onDismiss = { showChangePasswordDialog = false },
            onConfirm = { old, new ->
                scope.launch {
                    isChangingPassword = true
                    val (success, changeError) = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        secureStorage.changeMainPassword(old, new)
                    }
                    if (success) {
                        showChangePasswordDialog = false
                        isChangingPassword = false
                    } else {
                        isChangingPassword = false
                        android.widget.Toast.makeText(context, changeError ?: "Password change failed", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    // Change decoy password dialog
    if (showChangeDecoyPasswordDialog) {
        ChangePasswordDialog(
            title = if (wallet.isDecoyMode) "Change Password" else "Change Decoy Password",
            isLoading = isChangingDecoyPassword,
            onDismiss = { showChangeDecoyPasswordDialog = false },
            onConfirm = { old, new ->
                scope.launch {
                    isChangingDecoyPassword = true
                    val (success, changeError) = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        secureStorage.changeDecoyPassword(old, new)
                    }
                    if (success) {
                        showChangeDecoyPasswordDialog = false
                        isChangingDecoyPassword = false
                    } else {
                        isChangingDecoyPassword = false
                        android.widget.Toast.makeText(context, changeError ?: "Password change failed", android.widget.Toast.LENGTH_SHORT).show()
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
