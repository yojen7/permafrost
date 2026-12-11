package com.gorunjinian.metrovault.feature.transaction

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gorunjinian.metrovault.core.ui.components.MetroTopBar
import com.gorunjinian.metrovault.feature.scan.components.ScannerView
import com.gorunjinian.metrovault.feature.transaction.ScanPSBTViewModel.Stage
import com.gorunjinian.metrovault.feature.transaction.components.QrDensityButton
import com.gorunjinian.metrovault.feature.transaction.components.SignedPSBTDisplay
import com.gorunjinian.metrovault.feature.transaction.components.TransactionConfirmation

/**
 * PSBT scanning and signing: scan a PSBT in any supported QR format, review it, sign it, and show
 * the result as a QR again. [ScannerView] does the scanning and [ScanPSBTViewModel] the rest; this
 * file shows the stage it is at.
 */
@Composable
fun ScanPSBTScreen(
    onBack: () -> Unit,
    viewModel: ScanPSBTViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val stage = uiState.stage

    Scaffold(
        topBar = {
            MetroTopBar(
                title = "Sign PSBT",
                onBack = onBack,
                actions = {
                    if (stage is Stage.Signed) {
                        QrDensityButton(selected = uiState.density, onSelect = viewModel::setDensity)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            when (stage) {
                is Stage.Scanning -> ScannerView(
                    onScan = viewModel::onScan,
                    errorMessage = stage.error,
                    modifier = Modifier.weight(1f)
                )

                Stage.Parsing -> ParsingIndicator()

                is Stage.Reviewing -> TransactionConfirmation(
                    psbtDetails = stage.details,
                    outputsWithType = stage.outputs,
                    isProcessing = stage.isSigning,
                    errorMessage = stage.error,
                    onSign = viewModel::sign,
                    onCancel = viewModel::scanAgain,
                    signBlockedReason = stage.signBlockedReason
                )

                is Stage.Signed -> SignedPSBTDisplay(
                    signedQRResult = stage.qr,
                    selectedFormat = uiState.outputFormat,
                    isLoading = stage.isDrawingQr,
                    errorMessage = stage.error,
                    alternativePathsUsed = stage.signing.alternativePathsUsed,
                    addressLookupFallbackUsed = stage.signing.usedAddressLookupFallback,
                    addressLookupInputIndices = stage.signing.addressLookupInputIndices,
                    refusals = stage.signing.refusals,
                    onFormatChange = viewModel::setOutputFormat,
                    onScanAnother = viewModel::scanAgain,
                    onDone = onBack
                )
            }
        }
    }
}

@Composable
private fun ParsingIndicator() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(64.dp),
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Parsing transaction...",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
