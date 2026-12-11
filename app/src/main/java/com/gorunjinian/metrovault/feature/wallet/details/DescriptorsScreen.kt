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
 * DescriptorsScreen - Displays watch-only output descriptors with QR codes, for any account.
 * Permafrost exports no private (spending) descriptor.
 */

@Composable
fun DescriptorsScreen(
    wallet: Wallet,
    userPreferencesRepository: UserPreferencesRepository,
    onBack: () -> Unit
) {
    // Export mode: false = single-sig descriptor, true = multisig key (BIP48)
    var exportForMultisig by remember { mutableStateOf(false) }

    // BIP48 script type for multisig export
    var bip48ScriptType by remember { mutableStateOf(DerivationPaths.Bip48ScriptType.P2WSH) }

    val accountState = rememberAccountExportState(wallet)
    val baseDerivationPath = accountState.baseDerivationPath
    val selectedAccountNumber = accountState.selectedAccountNumber

    // Compute display data based on export mode
    val displayData = remember(selectedAccountNumber, baseDerivationPath, exportForMultisig, bip48ScriptType) {
        if (exportForMultisig) {
            // BIP48 multisig key expression export
            wallet.getBip48KeyExpressionForAccount(selectedAccountNumber, bip48ScriptType)
        } else {
            // Single-sig descriptor export
            if (baseDerivationPath.isEmpty()) return@remember ""
            wallet.getUnifiedDescriptorForAccount(baseDerivationPath, selectedAccountNumber)
        }
    }
    // Labels for display
    val fullLabel = if (exportForMultisig) "Watch-Only Multisig Key" else "Watch-Only Descriptor"

    val tapToCopyEnabled by userPreferencesRepository.tapToCopyEnabled.collectAsState()

    Scaffold(
        topBar = {
            MetroTopBar(
                title = "Descriptors",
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
                label = fullLabel,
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

            // Info card
            InfoCard(
                text = if (exportForMultisig) {
                    "Add this key expression to a multisig coordinator as this device's cosigner key."
                } else {
                    "Import this to an online wallet as a watch-only wallet."
                },
                tone = InfoTone.Neutral,
                textStyle = MaterialTheme.typography.bodyMedium
            )

            // QR Code
            TapToCopyQRCard(
                data = displayData,
                clipboardLabel = fullLabel,
                tapToCopyEnabled = tapToCopyEnabled,
                contentDescription = "$fullLabel QR Code - Tap to copy"
            )

            // Descriptor/Key text display
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors()
            ) {
                Text(
                    text = displayData,
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
