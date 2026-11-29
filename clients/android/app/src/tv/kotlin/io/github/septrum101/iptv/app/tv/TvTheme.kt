package io.github.septrum101.iptv.app.tv

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import io.github.septrum101.iptv.app.ui.IptvTheme

/** Short edge, in dp, of the canvas the TV screens are laid out against: 960×540dp. */
private const val CANVAS_SHORT_EDGE_DP = 540f

/**
 * Theme root of the TV build: [IptvTheme] with a TV type scale, inside a density pinned to the
 * 960×540dp canvas. Every TV screen (login, player overlays, channel panel, settings) is drawn
 * inside it, dialogs included — Compose dialogs inherit the parent's composition locals.
 */
@Composable
fun TvTheme(content: @Composable () -> Unit) {
    val system = LocalDensity.current
    val context = LocalContext.current
    // Recompute only when the display configuration changes. The logical display size is read
    // from the window manager rather than from the configuration, which also follows IME-driven
    // window resizes: opening a keyboard must not rescale the whole UI.
    val configuration = LocalConfiguration.current
    val shortEdgePx = remember(context, configuration) { context.displayShortEdgePx() }
        ?: minOf(configuration.screenWidthDp, configuration.screenHeightDp) * system.density
    // 960×540dp is the Android TV convention (1080p UI @320dpi, 720p @213dpi, 4K UI @640dpi),
    // but vendors ship other densities: this project's TCL reports 1080p @240dpi, i.e. a
    // 1280×720dp canvas, so every dp/sp renders at 75% of the size the layout was designed and
    // emulator-tested for and text is unreadable across the room. Deriving the density from the
    // short screen edge reproduces the stock value on compliant sets and only corrects outliers.
    // The system font scale passes through untouched.
    val canvas = Density(
        density = shortEdgePx / CANVAS_SHORT_EDGE_DP,
        fontScale = system.fontScale,
    )
    CompositionLocalProvider(LocalDensity provides canvas) {
        IptvTheme(typography = TvTypography, content = content)
    }
}

/** Short edge of the logical display in px (honours `wm size`; independent of window insets). */
@Suppress("DEPRECATION") // defaultDisplay / getRealMetrics: the only path below API 30
private fun Context.displayShortEdgePx(): Float? {
    val wm = getSystemService(WindowManager::class.java) ?: return null
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        wm.maximumWindowMetrics.bounds.let { minOf(it.width(), it.height()).toFloat() }
    } else {
        val display = wm.defaultDisplay ?: return null
        val metrics = DisplayMetrics()
        display.getRealMetrics(metrics)
        minOf(metrics.widthPixels, metrics.heightPixels).toFloat()
    }
}

/**
 * Type scale for the TV build: each step is one notch above the Material default. Those defaults
 * are tuned for a phone at arm's length; on a 960×540dp canvas watched from across the room the
 * normalised 14sp list text still reads too small, 16sp is comfortable. Layout paddings and column
 * widths stay in dp, only the text grows.
 */
internal val TvTypography: Typography = run {
    val base = Typography()
    fun TextStyle.at(size: Int, line: Int) = copy(fontSize = size.sp, lineHeight = line.sp)
    Typography(
        headlineMedium = base.headlineMedium.at(34, 44), // pairing code digits
        headlineSmall = base.headlineSmall.at(28, 36), // login title, seek hint
        titleLarge = base.titleLarge.at(24, 32),
        titleMedium = base.titleMedium.at(20, 28), // channel name overlay
        titleSmall = base.titleSmall.at(18, 24), // clock, panel titles
        bodyLarge = base.bodyLarge.at(18, 26),
        bodyMedium = base.bodyMedium.at(16, 24), // channel / program names, panel rows
        bodySmall = base.bodySmall.at(14, 20),
        labelLarge = base.labelLarge.at(16, 24),
        labelMedium = base.labelMedium.at(14, 20), // channel number, EPG time
        labelSmall = base.labelSmall.at(12, 16), // badges, secondary lines
    )
}
