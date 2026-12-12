package com.gorunjinian.metrovault.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.ui.components.MetroTopBar
import com.gorunjinian.metrovault.core.util.BuildVerification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Name, what the app is, what is needed to verify the installed build ([BuildVerification]), and
 * its origin and licence (GPL-3.0-or-later, section 5(a)).
 */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val verification = remember(context) { BuildVerification(context.applicationContext) }
    val certificates = remember(verification) {
        runCatching { verification.signingCertificateSha256() }.getOrNull()
    }
    // Reading the whole APK takes a moment, so it is hashed off the main thread
    val apkHash by produceState<String?>(initialValue = null, verification) {
        value = withContext(Dispatchers.IO) {
            runCatching { verification.apkSha256() }.getOrElse { "Couldn't read the installed APK" }
        }
    }

    Scaffold(
        topBar = {
            MetroTopBar(
                title = "About",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_logo),
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Permafrost",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = "A bare Bitcoin cold signer. Permafrost asks for no network permission. " +
                    "It reads transactions to sign from QR codes and gives the signatures back " +
                    "as QR codes.",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = "This build",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            verification.buildFacts().forEach { BuildFactRow(it) }
            BuildFactRow(
                BuildVerification.Fact(
                    "Signing certificate SHA-256",
                    certificates?.takeIf { it.isNotEmpty() }?.joinToString("\n") ?: "Couldn't read the signing certificate"
                )
            )
            BuildFactRow(BuildVerification.Fact("APK SHA-256", apkHash ?: "Computing…"))
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = "Permafrost is a modified version of MetroVault by Gorun Jinian. yojen7 " +
                    "changed it, starting on 2026-12-11.",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "It is free software under the GNU General Public License, version 3 or " +
                    "any later version (GPL-3.0-or-later), and comes with no warranty, to the " +
                    "extent permitted by law.",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** A label, and under it its value in a fixed-width font, so hashes can be compared character by character. */
@Composable
private fun BuildFactRow(fact: BuildVerification.Fact) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(
            text = fact.label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = fact.value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace
        )
    }
}
