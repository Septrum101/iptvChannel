package io.github.septrum101.iptv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import io.github.septrum101.iptv.core.PlayerFactory
import io.github.septrum101.iptv.tv.TvViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Full-screen player with a D-pad driven EPG side panel. */
@Composable
fun TvPlayerScreen(vm: TvViewModel, onExit: () -> Unit) {
    val url by vm.playUrl
    val channel by vm.currentChannel
    val epg by vm.epg.collectAsState()
    val message by vm.message.collectAsState()
    var showEpg by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }

    LaunchedEffect(channel?.uuid) { channel?.let { vm.loadEpg(it.uuid) } }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player?.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { player?.play() }
    DisposableEffect(Unit) {
        onDispose {
            player?.release()
            player = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyUp) return@onKeyEvent false
                when (e.key) {
                    Key.Menu, Key.DirectionUp, Key.DirectionDown -> {
                        showEpg = !showEpg
                        true
                    }
                    Key.Back -> {
                        if (showEpg) { showEpg = false; true } else { onExit(); true }
                    }
                    else -> false
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    channel?.name ?: "加载中…",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Spacer(Modifier.width(12.dp))
                if (!vm.isLive.value) {
                    Text("回看中 · 再按菜单键回直播", color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "菜单键：节目单",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.6f),
                )
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }

            Row(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    factory = { ctx -> PlayerView(ctx).apply { useController = true } },
                    update = { view ->
                        val u = url ?: return@AndroidView
                        val existing = player
                        when {
                            existing == null -> {
                                val p = PlayerFactory.create(view.context, u, vm.isLive.value)
                                player = p
                                view.player = p
                            }
                            existing.currentMediaItem?.localConfiguration?.uri?.toString() != u -> {
                                PlayerFactory.switchTo(existing, u, vm.isLive.value)
                            }
                        }
                    },
                )

                if (showEpg) {
                    var epgDate by remember(channel?.uuid) { mutableStateOf<String?>(null) } // null = 今天，换台重置
                    Column(
                        modifier = Modifier
                            .width(320.dp)
                            .fillMaxHeight()
                            .background(Color(0xE6101014))
                            .padding(12.dp),
                    ) {
                        Text("节目单 · ${channel?.name ?: ""}", style = MaterialTheme.typography.titleMedium, color = Color.White)
                        Spacer(Modifier.height(8.dp))
                        // 日期切换：今天起往前 7 天（服务端回看窗口）+ 明天
                        val dates = remember {
                            val cal = java.util.Calendar.getInstance()
                            val fmtFull = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                            val fmtShort = SimpleDateFormat("M/d", Locale.getDefault())
                            (0 downTo -7).map { offset ->
                                val c = cal.clone() as java.util.Calendar
                                c.add(java.util.Calendar.DAY_OF_MONTH, offset)
                                val label = when (offset) {
                                    0 -> "今天"
                                    -1 -> "昨天"
                                    -2 -> "前天"
                                    else -> fmtShort.format(c.time)
                                }
                                label to fmtFull.format(c.time)
                            } + ("明天" to fmtFull.format((cal.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_MONTH, 1) }.time))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            dates.forEach { (label, date) ->
                                FilterChip(
                                    selected = (epgDate ?: dates.firstOrNull { it.first == "今天" }?.second) == date,
                                    onClick = {
                                        epgDate = date
                                        channel?.let { vm.loadEpg(it.uuid, date) }
                                    },
                                    label = { Text(label) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        val programs = epg?.programs ?: emptyList()
                        LazyColumn {
                            items(programs, key = { "${it.start}-${it.name}" }) { p ->
                                val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = p.catchupUrl != null) {
                                            p.catchupUrl?.let { vm.playCatchup(it) }
                                        }
                                        .padding(vertical = 8.dp),
                                ) {
                                    Text(
                                        fmt.format(Date(p.start * 1000)),
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.width(48.dp),
                                    )
                                    Column {
                                        Text(p.name, color = Color.White, maxLines = 2)
                                        if (p.catchupUrl != null) {
                                            Text("可回看", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
