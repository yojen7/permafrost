package com.gorunjinian.metrovault.feature.transaction.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gorunjinian.metrovault.data.model.PsbtDetails
import com.gorunjinian.metrovault.domain.service.util.WalletConstants

/** Shown for a total past 21 million BTC, which no valid transaction has. */
private const val OUT_OF_RANGE = "Out of range"

/**
* Transaction confirmation component for reviewing PSBT details before signing.
 *
 * Displays:
 * - Inputs with addresses/UTXOs and amounts
 * - Outputs labeled CHANGE or RECEIVE with their address index ("CHANGE #57") when the address
 *   belongs to this wallet, NOT YOURS when the PSBT claims an output for this wallet that does not
 *   derive from its keys, and in the error colours with an "Untracked" note when it pays this
 *   wallet at an address index no wallet scans (both refuse the PSBT: the signing gate)
 * - Transaction Summary (net amount sent externally, tx size, fee rate, structure)
 * - Network fee, marked unverified (or unknown) in the warning colours when it cannot be proven,
 *   and a red warning when it is over 10% of what is sent or over 1,000 sats/vB (Sign stays offered)
 * - Total amount — excludes any output returning to this wallet (change AND receive self-spends)
 * - Sign and Cancel buttons
 * - Notices pinned above the scrolling content: a signing block, or the refusal from the last
 *   attempt. No refusal can be waived from here
 */
@Composable
fun TransactionConfirmation(
    psbtDetails: PsbtDetails,
    outputsWithType: List<OutputWithType>,
    isProcessing: Boolean,
    errorMessage: String,
    onSign: () -> Unit,
    onCancel: () -> Unit,
    /**
     * When non-null, the wallet won't sign this PSBT (the signing gate's refusal): this message is
     * shown and Sign is disabled.
     */
    signBlockedReason: String? = null
) {
    // Unit toggle state: true = sats, false = BTC
    var showInSats by remember { mutableStateOf(true) }

    // Input format toggle: true = addresses, false = UTXO (tx hash:index)
    var showAddresses by remember { mutableStateOf(true) }

    Column(modifier = Modifier.fillMaxSize()) {
        // ==================== PINNED NOTICES ====================
        // Anything that stops or questions signing sits above the scrolling content, so it is in
        // view the moment it appears. The Sign button is at the end of a long list; a card placed
        // after it was routinely off-screen exactly when it mattered.
        val blocked = signBlockedReason
        val error = errorMessage.takeIf { it.isNotEmpty() }
        BoxWithConstraints {
            // A notice may never crowd out the transaction it refers to: past this height its
            // text scrolls inside the card and the button stays put.
            val noticeMaxHeight = maxHeight * 0.45f
            val noticeModifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp)
            when {
                // A PSBT this wallet won't sign (Wallet.signPsbt checks again)
                blocked != null -> SigningNoticeCard(text = blocked, maxHeight = noticeMaxHeight, modifier = noticeModifier)
                error != null -> SigningNoticeCard(text = error, maxHeight = noticeMaxHeight, modifier = noticeModifier)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Centered title
            Text(
                text = "Transaction Details",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            // Toggles row - both side by side with equal width
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Address/UTXO toggle
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(8.dp)
                        )
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Address option
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (showAddresses) MaterialTheme.colorScheme.primary
                                else Color.Transparent
                            )
                            .clickable { showAddresses = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Addr",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (showAddresses) MaterialTheme.colorScheme.onPrimary
                                   else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    
                    // UTXO option
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (!showAddresses) MaterialTheme.colorScheme.primary
                                else Color.Transparent
                            )
                            .clickable { showAddresses = false }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "UTXO",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (!showAddresses) MaterialTheme.colorScheme.onPrimary
                                   else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                
                // Sats/BTC toggle
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(8.dp)
                        )
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Sats option
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (showInSats) MaterialTheme.colorScheme.primary
                                else Color.Transparent
                            )
                            .clickable { showInSats = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "sats",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (showInSats) MaterialTheme.colorScheme.onPrimary
                                   else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    
                    // BTC option
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (!showInSats) MaterialTheme.colorScheme.primary
                                else Color.Transparent
                            )
                            .clickable { showInSats = false }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "BTC",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (!showInSats) MaterialTheme.colorScheme.onPrimary
                                   else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // ==================== INPUTS SECTION ====================
            Card(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Inputs (${psbtDetails.inputs.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    psbtDetails.inputs.forEachIndexed { index, input ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Input address or UTXO based on toggle. Wraps so long (e.g. P2WSH multisig)
                            // addresses stay fully visible.
                            Text(
                                text = if (showAddresses) input.address
                                       else "${input.prevTxHash.take(8)}...${input.prevTxHash.takeLast(8)}:${input.prevTxIndex}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = formatAmount(input.value, showInSats),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (index < psbtDetails.inputs.size - 1) {
                            HorizontalDivider()
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // ==================== OUTPUTS SECTION ====================
            Card(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Outputs (${psbtDetails.outputs.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    outputsWithType.forEachIndexed { index, outputWithType ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Wraps so long (e.g. P2WSH multisig) addresses stay fully visible
                                    Text(
                                        text = outputWithType.output.address,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (outputWithType.isOurAddress)
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                            else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    when {
                                        outputWithType.claimMismatch -> ClaimMismatchBadge()
                                        outputWithType.untrackedIndex -> UntrackedIndexBadge(outputWithType.addressLabel ?: "UNTRACKED")
                                        // "CHANGE #57", "RECEIVE #3": the address of this wallet it pays
                                        outputWithType.isChangeAddress == true -> OutputBadge(
                                            text = outputWithType.addressLabel ?: "CHANGE",
                                            textColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                            background = MaterialTheme.colorScheme.secondaryContainer
                                        )
                                        outputWithType.isOurAddress -> OutputBadge(
                                            text = outputWithType.addressLabel ?: "RECEIVE",
                                            textColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                            background = MaterialTheme.colorScheme.tertiaryContainer
                                        )
                                    }
                                }
                                if (outputWithType.claimMismatch) ClaimMismatchNote()
                                if (outputWithType.untrackedIndex) UntrackedIndexNote()
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = formatAmount(outputWithType.output.value, showInSats),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (outputWithType.isOurAddress)
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                    else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (index < outputsWithType.size - 1) {
                            HorizontalDivider()
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            
            // ==================== TRANSACTION SUMMARY ====================
            // Sum of outputs leaving this wallet (excludes both change and receive self-spends).
            // Null when the amounts are out of range (see sendingTotal), and then shown as such
            val netSent = sendingTotal(psbtDetails, outputsWithType)
            val virtualSize = psbtDetails.virtualSize
            val feeRate = if (psbtDetails.fee != null && virtualSize != null && virtualSize > 0) {
                psbtDetails.fee.toDouble() / virtualSize
            } else null
            // Otherwise the fee is only what the PSBT declares, or unknown: shown in warning colors
            val feeVerified = psbtDetails.fee != null && psbtDetails.feeVerified
            // A fee over 10% of what is sent, or over 1,000 sats/vB: said in red, Sign still offered
            val feeWarnings = feeWarnings(psbtDetails, netSent)
            
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Transaction Summary",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    
                    // Net Amount Sent (excluding change)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Sending:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = netSent?.let { formatAmount(it, showInSats) } ?: OUT_OF_RANGE,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (netSent != null) Color.Unspecified else MaterialTheme.colorScheme.error
                        )
                    }
                    
                    // Transaction Size
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Transaction Size:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        // Null when an input isn't native segwit: unknown, and signing is refused
                        Text(
                            text = virtualSize?.let { "$it vBytes" } ?: "Unknown",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (virtualSize != null) Color.Unspecified else MaterialTheme.colorScheme.error
                        )
                    }
                    
                    // Fee Rate
                    feeRate?.let { rate ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (feeVerified) "Fee Rate:" else "Fee Rate (unverified):",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (feeVerified) MaterialTheme.colorScheme.onSurfaceVariant
                                    else MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = formatFeeRate(rate),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (feeVerified) Color.Unspecified else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    
                    // Input/Output count
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Structure:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${psbtDetails.inputs.size} input${if (psbtDetails.inputs.size != 1) "s" else ""} → ${psbtDetails.outputs.size} output${if (psbtDetails.outputs.size != 1) "s" else ""}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Fee section. Always shown: a fee that is only declared, or unknown, says so and why
            // rather than disappearing, since it is what exposes an absurd fee; one that crosses a
            // limit says which, and by how much.
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (feeVerified) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (feeVerified || psbtDetails.fee == null) "Network Fee:" else "Network Fee (unverified):",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = psbtDetails.fee?.let { formatAmount(it, showInSats) }
                            ?: if (psbtDetails.amountsInRange) "Unknown" else OUT_OF_RANGE,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (feeWarnings.isEmpty()) Color.Unspecified else MaterialTheme.colorScheme.error
                    )
                }
                feeWarnings.forEach { warning ->
                    Text(
                        text = warning.text(showInSats),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    )
                }
                if (!feeVerified) {
                    Text(
                        text = when {
                            !psbtDetails.amountsInRange ->
                                "The amounts add up to more than 21 million BTC, so this transaction can never be valid."
                            psbtDetails.fee == null -> "An input does not state its amount, so the fee cannot be worked out."
                            else -> "Previous transactions missing; correct only if you sign these inputs once."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Total amount (only count payments leaving the wallet; ignore change AND receive self-spends).
            // Includes the fee only when it is known, and says when that fee is unverified. Both terms
            // are within 21 million BTC either way, so the sum cannot overflow.
            val totalAmount = netSent?.let { it + (psbtDetails.fee ?: 0) }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = when {
                                feeVerified -> "Total Amount:"
                                psbtDetails.fee == null -> "Total (excl. fee):"
                                else -> "Total (unverified):"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = totalAmount?.let { formatAmount(it, showInSats) } ?: OUT_OF_RANGE,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    // Not for an unverified fee, which is what to check, nor a fee of 0 (see isSelfSend)
                    if (isSelfSend(psbtDetails, netSent)) {
                        Text(
                            text = "Self-Send — only the fee leaves your wallet",
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(32.dp))

            // Sign button
            Button(
                onClick = onSign,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                enabled = !isProcessing && signBlockedReason == null
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text("Sign Transaction", style = MaterialTheme.typography.titleMedium)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Cancel button
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Cancel")
            }
        }
    }
}

/**
 * The danger card pinned above the transaction details. Its height is capped by [maxHeight] so it
 * can never push the details off screen: past the cap the text scrolls inside the card while the
 * optional [action] stays visible beneath it.
 */
@Composable
private fun SigningNoticeCard(
    text: String,
    maxHeight: Dp,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = text,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            )
        }
    }
}

/** Flags an output the PSBT claims for this wallet although its script does not derive from it. */
@Composable
private fun ClaimMismatchBadge() = OutputBadge(
    text = "NOT YOURS",
    textColor = MaterialTheme.colorScheme.onErrorContainer,
    background = MaterialTheme.colorScheme.errorContainer
)

/** The line under a [ClaimMismatchBadge] output saying what the badge means. */
@Composable
private fun ClaimMismatchNote() {
    Text(
        text = "The PSBT marks this output as yours, but it does not pay this wallet.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(top = 4.dp)
    )
}

/**
 * Flags an output that pays this wallet at an address index no wallet scans, with that address:
 * "CHANGE #2000", in the error colours. Such an output refuses the PSBT.
 */
@Composable
private fun UntrackedIndexBadge(addressLabel: String) = OutputBadge(
    text = addressLabel,
    textColor = MaterialTheme.colorScheme.onErrorContainer,
    background = MaterialTheme.colorScheme.errorContainer
)

/** The line under an [UntrackedIndexBadge] output saying what the badge means. */
@Composable
private fun UntrackedIndexNote() {
    Text(
        text = "Untracked: past the first ${WalletConstants.SINGLE_SIG_ADDRESS_GAP} addresses of its " +
            "branch, which Permafrost shows and checks. Your wallets may never find these coins.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(top = 4.dp)
    )
}

/** A small rounded badge (e.g. CHANGE / RECEIVE) shown beside an output address. */
@Composable
internal fun OutputBadge(text: String, textColor: Color, background: Color) {
    Spacer(modifier = Modifier.width(8.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = textColor,
        modifier = Modifier
            .background(background, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}
