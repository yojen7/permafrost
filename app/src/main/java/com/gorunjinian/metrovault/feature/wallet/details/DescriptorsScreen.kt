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
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.core.ui.components.TapToCopyQRCard

/**
 * The one export: the open account's public descriptor, `wpkh()` around the origin-qualified
 * account xpub with the `<0;1>` step, a wildcard and a checksum, as a plain-text QR for Sparrow.
 * Permafrost exports no private (spending) descriptor and no other key format.
 */

@Composable
fun DescriptorsScreen(
    wallet: Wallet,
    userPreferencesRepository: UserPreferencesRepository,
    onBack: () -> Unit
) {
    val descriptor = remember { wallet.getExportDescriptor().orEmpty() }
    val accountPath = remember { wallet.getActiveDerivationPath().orEmpty() }
    val label = "Watch-Only Descriptor"

    val tapToCopyEnabled by userPreferencesRepository.tapToCopyEnabled.collectAsState()

    Scaffold(
        topBar = {
            MetroTopBar(
                title = "Export to Sparrow",
                onBack = onBack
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

            Text(
                text = "Account $accountPath",
                style = MaterialTheme.typography.titleMedium
            )

            InfoCard(
                text = "In Sparrow, add this account as a watch-only wallet: Airgapped Hardware " +
                    "Wallet, then Krux, and scan this QR code.",
                tone = InfoTone.Neutral,
                textStyle = MaterialTheme.typography.bodyMedium
            )

            TapToCopyQRCard(
                data = descriptor,
                clipboardLabel = label,
                tapToCopyEnabled = tapToCopyEnabled,
                contentDescription = "$label QR Code"
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors()
            ) {
                Text(
                    text = descriptor,
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
