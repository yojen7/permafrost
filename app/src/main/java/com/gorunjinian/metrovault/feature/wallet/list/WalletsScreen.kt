package com.gorunjinian.metrovault.feature.wallet.list

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.storage.SecureStorage
import com.gorunjinian.metrovault.core.ui.dialogs.DeleteWalletDialogs
import com.gorunjinian.metrovault.core.ui.dialogs.InfoDialog
import com.gorunjinian.metrovault.core.ui.dialogs.PassphrasePrompt
import com.gorunjinian.metrovault.core.ui.dialogs.RenameDialog
import com.gorunjinian.metrovault.core.ui.dialogs.rememberPassphrasePromptState
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.WalletMetadata

/**
 * The vault's wallet list (a vault holds one wallet). [contentPadding] is applied inside the list
 * so the card can scroll out from under any overlay at the bottom (the Home screen's floating
 * nav) instead of being cut off by it.
 */
@Composable
fun WalletsListContent(
    wallet: Wallet,
    secureStorage: SecureStorage,
    isEditMode: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    onWalletClick: (String) -> Unit
) {
    val wallets by wallet.wallets.collectAsState()
    val view = LocalView.current
    var showRenameDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    val passphrasePrompt = rememberPassphrasePromptState(wallet)
    var errorMessage by remember { mutableStateOf("") }

    // Delete wallet dialog state (single state drives the reusable component)
    var walletToDelete by remember { mutableStateOf<WalletMetadata?>(null) }
    val scope = rememberCoroutineScope()

    if (wallets.isEmpty()) {
        // Empty State, centered in the area the bottom overlay leaves visible
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_wallet),
                    contentDescription = null,
                    modifier = Modifier.size(80.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
                Text(
                    "No wallets yet",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
                Text(
                    "Tap Add to create or import one, or Scan to read a QR code",
                    // Wraps on narrow screens, which would leave the second line flush left
                    modifier = Modifier.padding(horizontal = 32.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    textAlign = TextAlign.Center
                )
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(
                items = wallets,
                key = { walletItem -> walletItem.id }
            ) { walletItem ->
                val isWalletTestnet = remember(walletItem.derivationPath) {
                    DerivationPaths.isTestnet(walletItem.derivationPath)
                }

                WalletCard(
                    name = walletItem.name,
                    masterFingerprint = walletItem.masterFingerprint.uppercase(),
                    isTestnet = isWalletTestnet,
                    isEditMode = isEditMode,
                    onClick = {
                        if (isEditMode) {
                            // In edit mode, tapping card opens rename dialog
                            showRenameDialog = walletItem.id to walletItem.name
                        } else {
                            // Normal mode: navigate to wallet details
                            passphrasePrompt.open(walletItem) { onWalletClick(walletItem.id) }
                        }
                    },
                    onLongPress = {
                        // Long press to delete wallet (only when not in edit mode)
                        if (!isEditMode) {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            walletToDelete = walletItem
                        }
                    }
                )
            }
        }
    }

    if (showRenameDialog != null) {
        val (walletId, currentName) = showRenameDialog!!
        RenameDialog(
            title = "Rename Wallet",
            label = "Wallet Name",
            currentName = currentName,
            onDismiss = { showRenameDialog = null },
            onConfirm = { newName ->
                scope.launch {
                    if (wallet.renameWallet(walletId, newName)) {
                        showRenameDialog = null
                    } else {
                        errorMessage = "Failed to rename wallet. Session might be expired."
                    }
                }
            }
        )
    }

    PassphrasePrompt(passphrasePrompt)

    if (errorMessage.isNotEmpty()) {
        InfoDialog(title = "Error", onDismiss = { errorMessage = "" }) {
            Text(errorMessage)
        }
    }
    
    // Delete wallet dialogs (reusable component handles both confirmation and password steps)
    DeleteWalletDialogs(
        walletToDelete = walletToDelete,
        wallet = wallet,
        secureStorage = secureStorage,
        onDismiss = { walletToDelete = null },
        onDeleted = { walletToDelete = null }
    )
}

@Composable
fun WalletCard(
    name: String,
    masterFingerprint: String = "",
    isTestnet: Boolean = false,
    elevation: androidx.compose.ui.unit.Dp = 2.dp,
    isEditMode: Boolean = false,
    onClick: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongPress
            ),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = elevation),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Main card content
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                // In edit mode, use primary color to hint it's editable
                                color = if (isEditMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            WalletBadges(isTestnet = isTestnet)
                        }
                        if (masterFingerprint.isNotEmpty() && !isEditMode) {
                            Text(
                                text = masterFingerprint,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The badges after a wallet's name, each emitted into the caller's row. */
@Composable
fun WalletBadges(isTestnet: Boolean) {
    if (isTestnet) {
        WalletBadge("Testnet", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun WalletBadge(text: String, color: Color, contentColor: Color) {
    Surface(color = color, contentColor = contentColor, shape = RoundedCornerShape(4.dp)) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium
        )
    }
}
