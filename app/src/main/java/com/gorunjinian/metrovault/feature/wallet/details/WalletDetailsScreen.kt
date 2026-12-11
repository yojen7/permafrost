package com.gorunjinian.metrovault.feature.wallet.details

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.ui.components.ActionCard
import com.gorunjinian.metrovault.core.ui.components.MetroTopBar
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.core.storage.SecureStorage
import com.gorunjinian.metrovault.core.ui.dialogs.DeleteWalletDialogs
import com.gorunjinian.metrovault.data.model.AddressFormat
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.WalletFeature
import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository

@Composable
fun WalletDetailsScreen(
    wallet: Wallet,
    secureStorage: SecureStorage,
    userPreferencesRepository: UserPreferencesRepository,
    onOpenFeature: (WalletFeature) -> Unit,
    onLock: () -> Unit,
    onBack: () -> Unit
) {
    val view = LocalView.current
    
    // Collect wallets to get the active wallet metadata
    val wallets by wallet.wallets.collectAsState()
    val activeWalletId = wallet.getActiveWalletId()
    val activeWalletMetadata = wallets.find { it.id == activeWalletId }
    
    // Settings
    val differentAccountsEnabled by userPreferencesRepository.differentAccountsEnabled.collectAsState()
    val activeAccountNumber = wallet.getActiveAccountNumber()
    
    // Delete wallet dialog state
    var walletToDelete by remember { mutableStateOf<WalletMetadata?>(null) }
    
    // Calculate isTestnet early for app bar badge
    val derivationPath = wallet.getActiveWalletDerivationPath()
    val isTestnet = DerivationPaths.isTestnet(derivationPath)

    val scrollState = rememberScrollState()

    Scaffold(
        topBar = {
            MetroTopBar(
                title = wallet.getActiveWalletName(),
                onBack = onBack,
                actions = {
                    // Testnet badge
                    if (isTestnet) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Testnet",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    // Circular container mirrors the home screen's lock button
                    IconButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            wallet.emergencyWipe()
                            onLock()
                        }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_lock),
                                contentDescription = "Lock",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scrollState)
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Wallet Info Card
            val walletType = when (DerivationPaths.getPurpose(derivationPath)) {
                84 -> if (isTestnet) "Native SegWit (tb1q...)" else "Native SegWit (bc1...)"
                49 -> if (isTestnet) "Nested SegWit (2...)" else "Nested SegWit (3...)"
                44 -> if (isTestnet) "Legacy (m/n...)" else "Legacy (1...)"
                else -> "Unknown"
            }
            val fingerprint = wallet.getMasterFingerprint()
            
            // Check for fingerprint mismatch (different passphrase entered)
            val originalFingerprint = activeWalletMetadata?.masterFingerprint
            val fingerprintMismatch = fingerprint != null && 
                                      originalFingerprint != null && 
                                      fingerprint != originalFingerprint

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Address Type",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                        )
                        Text(
                            text = walletType,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Derivation Path",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                        )

                        // Scroll a long value on a single line.
                        // padding(start) before horizontalScroll keeps a fixed gap from the label.
                        Row(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .padding(start = 16.dp)
                                .horizontalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = derivationPath,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    // Master fingerprint, red when it differs from the stored one
                    if (fingerprint != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Master Fingerprint",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                            )

                            Text(
                                text = fingerprint.uppercase(),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (fingerprintMismatch)
                                    MaterialTheme.colorScheme.error  // RED when mismatch
                                else
                                    MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            Text(
                text = "Wallet Operations",
                style = MaterialTheme.typography.titleLarge
            )

            // The Different Accounts card follows a user preference.
            ActionCard(
                icon = R.drawable.ic_qr_code_scanner,
                title = "Sign PSBT",
                description = "Scan and sign a transaction",
                onClick = { onOpenFeature(WalletFeature.SIGN_PSBT) }
            )

            ActionCard(
                icon = R.drawable.ic_addresses,
                title = "View Addresses",
                description = "Generate and view public addresses",
                onClick = { onOpenFeature(WalletFeature.VIEW_ADDRESSES) }
            )

            ActionCard(
                icon = R.drawable.ic_upload,
                title = "Export",
                description = "Export the watch-only descriptor or the seed phrase",
                onClick = { onOpenFeature(WalletFeature.EXPORT) }
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Advanced",
                style = MaterialTheme.typography.titleLarge
            )

            if (differentAccountsEnabled) {
                ActionCard(
                    icon = R.drawable.ic_accounts,
                    title = "Different Accounts",
                    description = "Manage BIP44 account numbers (current: $activeAccountNumber)",
                    onClick = { onOpenFeature(WalletFeature.DIFFERENT_ACCOUNTS) }
                )
            }

            // Any stored single-seed wallet can move between the address formats and between
            // mainnet and testnet. The same seed backs every
            // choice — only the address tree changes.
            ActionCard(
                icon = R.drawable.ic_tune,
                title = "Address Type & Network",
                description = "Currently: ${AddressFormat.fromPath(derivationPath).label(isTestnet)}",
                onClick = { onOpenFeature(WalletFeature.CHANGE_ADDRESS_TYPE) }
            )

            ActionCard(
                icon = R.drawable.ic_delete,
                title = "Delete Wallet",
                description = "Permanently remove this wallet",
                onClick = { walletToDelete = activeWalletMetadata },
                iconTint = MaterialTheme.colorScheme.error
            )
        }
    }

    // Delete wallet dialogs (reusable component handles both confirmation and password steps)
    DeleteWalletDialogs(
        walletToDelete = walletToDelete,
        wallet = wallet,
        secureStorage = secureStorage,
        onDismiss = { walletToDelete = null },
        onDeleted = {
            walletToDelete = null
            onBack() // Navigate back to home after deletion
        }
    )
}
