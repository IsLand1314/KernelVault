package com.khazix.kernelvault

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val KernelVaultColors = darkColorScheme(
    primary = Color(0xFFB7FF4A),
    secondary = Color(0xFF5CF0A0),
    tertiary = Color(0xFFFFD166),
    background = Color(0xFF07130F),
    surface = Color(0xFF0D1B14),
    onPrimary = Color(0xFF10200E),
    onSecondary = Color(0xFF082015),
    onBackground = Color(0xFFE8F8D8),
    onSurface = Color(0xFFE8F8D8),
)

@Composable
fun KernelVaultTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = KernelVaultColors,
        content = content,
    )
}
