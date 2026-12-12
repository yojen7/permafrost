package com.gorunjinian.metrovault.core.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import com.gorunjinian.metrovault.core.qr.QRCodeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Square QR card for the descriptor export screen.
 *
 * Generates the QR bitmap off the main thread whenever [data] changes (showing a
 * progress indicator meanwhile) and recycles it when the card leaves composition.
 */
@Composable
fun QRCard(
    data: String,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(data) {
        if (data.isNotEmpty()) {
            qrBitmap = null // Show loading
            withContext(Dispatchers.IO) {
                qrBitmap = QRCodeUtils.generateQRCode(data)
            }
        }
    }

    // Security: don't leave the QR bitmap in memory after leaving the screen
    DisposableEffect(Unit) {
        onDispose {
            qrBitmap?.recycle()
            qrBitmap = null
            System.gc() // Hint to garbage collector
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
    ) {
        val qr = qrBitmap
        if (qr != null) {
            Card(modifier = Modifier.fillMaxSize()) {
                Image(
                    bitmap = qr.asImageBitmap(),
                    contentDescription = contentDescription,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            CircularProgressIndicator()
        }
    }
}
