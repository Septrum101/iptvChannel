package io.github.septrum101.iptv.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF6EA8FF),
    background = Color(0xFF101014),
    surface = Color(0xFF17171C),
    surfaceVariant = Color(0xFF1F1F26),
)

@Composable
fun IptvTheme(content: @Composable () -> Unit) {
    // The player-first UI always uses the dark palette.
    MaterialTheme(colorScheme = DarkScheme, content = content)
}
