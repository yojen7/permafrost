package com.gorunjinian.metrovault.feature.wallet.details

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gorunjinian.metrovault.core.ui.components.InfoCard
import com.gorunjinian.metrovault.core.ui.components.InfoTone
import com.gorunjinian.metrovault.core.ui.components.MetroTopBar
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.core.ui.components.SegmentedToggle
import com.gorunjinian.metrovault.core.ui.components.TapToCopyQRCard
import com.gorunjinian.metrovault.feature.wallet.details.components.AccountSelectorDropdown
import com.gorunjinian.metrovault.feature.wallet.details.components.Bip48ScriptTypeToggle
import com.gorunjinian.metrovault.feature.wallet.details.components.rememberAccountExportState

/**
 * AccountKeysScreen - Displays extended public keys with QR codes, for any account. Permafrost
 * shows no private key: the seed is the backup.
 */

@Composable
fun AccountKeysScreen(
    wallet: Wallet,
    userPreferencesRepository: UserPreferencesRepository,
    onBack: () -> Unit
) {
    // Export mode: false = single-sig key, true = multisig key (BIP48)
    var exportForMultisig by remember { mutableStateOf(false) }

    // BIP48 script type for multisig export
    var bip48ScriptType by remember { mutableStateOf(DerivationPaths.Bip48ScriptType.P2WSH) }

    val accountState = rememberAccountExportState(wallet)
    val baseDerivationPath = accountState.baseDerivationPath
    val selectedAccountNumber = accountState.selectedAccountNumber

    // Compute keys based on export mode
    val displayKey = remember(selectedAccountNumber, baseDerivationPath, exportForMultisig, bip48ScriptType) {
        if (exportForMultisig) {
            // BIP48 multisig key export
            wallet.getBip48XpubForAccount(selectedAccountNumber, bip48ScriptType)
        } else {
            // Single-sig key export
            if (baseDerivationPath.isEmpty()) return@remember ""
            wallet.getXpubForAccount(baseDerivationPath, selectedAccountNumber)
        }
    }

    // Key prefix for display label: the four letters every SLIP-132 or BIP-32 public key starts with
    val keyPrefix = displayKey.take(4).takeIf { it.endsWith("pub") } ?: "xpub"

    val exportLabel = if (exportForMultisig) "Multisig Public Key" else "Extended Public Key"

    val tapToCopyEnabled by userPreferencesRepository.tapToCopyEnabled.collectAsState()

    Scaffold(
        topBar = {
            MetroTopBar(
                title = "Account Keys",
                onBack = onBack,
                actions = {
                    // Single-sig / Multisig Toggle in App Bar
                    SegmentedToggle(
                        firstOption = "Single-sig",
                        secondOption = "Multisig",
                        isSecondSelected = exportForMultisig,
                        onSelectFirst = { exportForMultisig = false },
                        onSelectSecond = { exportForMultisig = true },
                        modifier = Modifier.padding(end = 8.dp),
                        compact = true
                    )
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(0.dp))

            AccountSelectorDropdown(
                label = "$exportLabel ($keyPrefix)",
                state = accountState,
                accountDetail = { accountNum ->
                    if (exportForMultisig) {
                        DerivationPaths.bip48(accountNum, bip48ScriptType, wallet.isActiveWalletTestnet())
                    } else {
                        DerivationPaths.withAccountNumber(baseDerivationPath, accountNum)
                    }
                }
            )

            // BIP48 Script Type Selector (only shown in multisig mode)
            if (exportForMultisig) {
                Bip48ScriptTypeToggle(
                    scriptType = bip48ScriptType,
                    onScriptTypeChange = { bip48ScriptType = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (exportForMultisig) {
                // Info card for multisig public key
                InfoCard(
                    text = "Import this key into a multisig coordinator.",
                    tone = InfoTone.Neutral,
                    textStyle = MaterialTheme.typography.bodyMedium
                )
            }

            // QR Code
            TapToCopyQRCard(
                data = displayKey,
                clipboardLabel = exportLabel,
                tapToCopyEnabled = tapToCopyEnabled,
                contentDescription = "Public Key QR Code - Tap to copy"
            )

            // Key text display
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors()
            ) {
                Text(
                    text = displayKey,
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
