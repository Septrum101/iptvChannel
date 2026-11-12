package io.github.septrum101.iptv.tv.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val TvScheme = darkColorScheme(
    primary = Color(0xFF6EA8FF),
    background = Color(0xFF000000),
    surface = Color(0xFF101014),
    surfaceVariant = Color(0xFF1A1A22),
)

@Composable
fun TvTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TvScheme, content = content)
}
