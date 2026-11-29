package io.github.septrum101.iptv.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF6EA8FF),
    background = Color(0xFF101014),
    surface = Color(0xFF17171C),
    surfaceVariant = Color(0xFF1F1F26),
)

/** `typography` defaults to the Material scale (phone); the TV build passes its own, see TvTheme. */
@Composable
fun IptvTheme(typography: Typography = Typography(), content: @Composable () -> Unit) {
    // The player-first UI always uses the dark palette.
    MaterialTheme(colorScheme = DarkScheme, typography = typography, content = content)
}
