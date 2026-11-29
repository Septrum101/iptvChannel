package io.github.septrum101.iptv.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** Catch-up progress label: h:mm:ss once past the first hour, otherwise m:ss. */
internal fun formatPlaybackMs(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/**
 * Catch-up seek bar, shared by the phone and the TV player: drag or tap to jump
 * (24dp touch target, 4dp track, thumb at the current position). The scrubbing
 * callbacks drive the centered time indicator.
 */
@Composable
internal fun Scrubber(
    fraction: Float,
    onScrub: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onScrubCancel: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var scrubFrac by remember { mutableStateOf<Float?>(null) }
    BoxWithConstraints(
        modifier = modifier
            .height(24.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { off ->
                        val f = (off.x / size.width).coerceIn(0f, 1f)
                        scrubFrac = f; onScrub(f)
                    },
                    onHorizontalDrag = { change, _ ->
                        val f = (change.position.x / size.width).coerceIn(0f, 1f)
                        scrubFrac = f; onScrub(f)
                    },
                    onDragEnd = { scrubFrac?.let(onScrubEnd); scrubFrac = null },
                    onDragCancel = { scrubFrac = null; onScrubCancel() },
                )
            }
            .pointerInput(Unit) {
                // A tap (drag that never passes the touch slop) jumps straight to the spot.
                detectTapGestures { off -> onScrubEnd((off.x / size.width).coerceIn(0f, 1f)) }
            },
    ) {
        val frac = (scrubFrac ?: fraction).coerceIn(0f, 1f)
        // 4dp visual track, centered inside the 24dp touch target
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.3f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(frac)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
        // Thumb at the current position (grows while dragging)
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = maxWidth * frac)
                .graphicsLayer { translationX = -size.width / 2f } // center the thumb on its position
                .size(if (scrubFrac != null) 18.dp else 12.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White)
                .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(50)),
        )
    }
}
