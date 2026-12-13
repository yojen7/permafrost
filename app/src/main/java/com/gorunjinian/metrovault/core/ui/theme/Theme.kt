package com.gorunjinian.metrovault.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * The theme of the screens that are still Compose: dark, in the system's dynamic colors. It goes
 * with the last of them; the app's own look is the fixed dark theme in res/values.
 */
@Composable
fun MetroVaultTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = dynamicDarkColorScheme(LocalContext.current),
        typography = Typography,
        content = content
    )
}
