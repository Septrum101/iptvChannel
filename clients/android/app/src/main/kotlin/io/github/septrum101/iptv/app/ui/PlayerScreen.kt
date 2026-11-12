package io.github.septrum101.iptv.app.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.septrum101.iptv.app.AppViewModel
import io.github.septrum101.iptv.core.Channel
import io.github.septrum101.iptv.core.PlayerFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 独立作用域的淡入淡出容器（规避嵌套 RowScope 的 AnimatedVisibility 歧义）。 */
@Composable
private fun FadeOverlay(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(),
        exit = fadeOut(),
    ) { content() }
}

/** 全屏播放页：自绘控制层 + 频道/节目单侧栏。 */
@Composable
fun PlayerScreen(vm: AppViewModel, uuid: String, onExit: () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val activity = context as? Activity
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    val url by vm.playUrl
    val channel by vm.currentChannel
    val epg by vm.epg.collectAsState()
    val channels by vm.channels.collectAsState()
    val nowMap by vm.nowMap.collectAsState()
    val isLive by vm.isLive
    val epgDate by vm.epgDate

    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var panelOpen by remember { mutableStateOf(false) }
    var panelTab by remember { mutableStateOf(0) }
    var buffering by remember { mutableStateOf(true) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var catchupProgress by remember { mutableStateOf(0f) }
    var speedActive by remember { mutableStateOf(false) } // 正在长按 2x
    var holdHandled by remember { mutableStateOf(false) } // 长按后抑制本次点击
    val gestureScope = rememberCoroutineScope()

    LaunchedEffect(uuid) {
        val ch = vm.channels.value.firstOrNull { it.uuid == uuid }
        if (ch != null && vm.currentChannel.value?.uuid != uuid) {
            vm.play(ch)
        }
        vm.loadEpg(uuid, vm.epgDate.value)
    }
    LaunchedEffect(channel?.uuid) {
        channel?.let { vm.loadEpg(it.uuid, vm.epgDate.value) }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player?.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { player?.play() }
    DisposableEffect(Unit) {
        onDispose {
            player?.release()
            player = null
        }
    }

    // 播放器状态监听
    DisposableEffect(player) {
        val p = player
        if (p == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) playerError = null
            }

            override fun onPlayerError(error: PlaybackException) {
                playerError = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                        "网络连接失败（未在 IPTV 网络内无法播放直播）"
                    else -> "播放失败：${error.errorCodeName}"
                }
            }
        }
        p.addListener(listener)
        onDispose { p.removeListener(listener) }
    }

    // 回看进度条
    LaunchedEffect(isLive, url) {
        catchupProgress = 0f
        while (!isLive) {
            val p = player
            if (p != null && p.duration > 0) {
                catchupProgress = (p.currentPosition.toFloat() / p.duration).coerceIn(0f, 1f)
            }
            delay(1000)
        }
    }

    // 切换节目/频道时复位倍速状态
    LaunchedEffect(url) {
        speedActive = false
        holdHandled = false
    }

    // 控制层 4 秒自动隐藏
    LaunchedEffect(controlsVisible, playerError, buffering, panelOpen) {
        if (controlsVisible && playerError == null && !buffering && !panelOpen) {
            delay(4000)
            controlsVisible = false
        }
    }

    BackHandler {
        when {
            panelOpen -> panelOpen = false
            !isLive -> vm.backToLive()
            else -> onExit()
        }
    }

    fun retry() {
        val u = url ?: return
        player?.let { PlayerFactory.switchTo(it, u, isLive) }
        playerError = null
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Row(modifier = Modifier.fillMaxSize()) {
            // ---- 播放区域 ----
            // 点击：切换控制层；回看时长按：2 倍速，松开恢复。
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(isLive, url) {
                        detectTapGestures(
                            onTap = {
                                if (holdHandled) {
                                    holdHandled = false
                                    return@detectTapGestures
                                }
                                controlsVisible = !controlsVisible
                            },
                            onPress = {
                                val speedJob = gestureScope.launch {
                                    delay(400)
                                    if (!isLive) {
                                        player?.setPlaybackSpeed(2f)
                                        speedActive = true
                                        holdHandled = true
                                    }
                                }
                                try {
                                    awaitRelease()
                                } finally {
                                    speedJob.cancel()
                                    if (speedActive) {
                                        player?.setPlaybackSpeed(1f)
                                        speedActive = false
                                    }
                                }
                            },
                        )
                    },
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    },
                    update = { view ->
                        val u = url ?: return@AndroidView
                        val existing = player
                        when {
                            existing == null -> {
                                val p = PlayerFactory.create(view.context, u, isLive)
                                player = p
                                view.player = p
                            }
                            existing.currentMediaItem?.localConfiguration?.uri?.toString() != u -> {
                                PlayerFactory.switchTo(existing, u, isLive)
                                buffering = true
                            }
                        }
                    },
                )

                // 缓冲中
                if (buffering && playerError == null && url != null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }

                // 长按 2 倍速指示（置顶，不遮挡画面主体）
                if (speedActive) {
                    Surface(
                        color = Color(0xB3000000),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        ) {
                            Icon(
                                Icons.Filled.FastForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text("2倍速中", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                // 错误态
                if (playerError != null) {
                    Surface(
                        color = Color(0xCC101014),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp).width(320.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(playerError ?: "", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "直播需要在 IPTV 专网内；回看节目可正常播放",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.6f),
                            )
                            Spacer(Modifier.height(12.dp))
                            Row {
                                Button(onClick = { retry() }) {
                                    Icon(Icons.Filled.Refresh, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("重试")
                                }
                                Spacer(Modifier.width(12.dp))
                                Surface(onClick = { panelTab = 1; panelOpen = true }, shape = RoundedCornerShape(20.dp)) {
                                    Text("看回看", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }

                // ---- 顶部叠加层 ----
                FadeOverlay(
                    visible = controlsVisible,
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onExit) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = Color.White)
                        }
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    channel?.name ?: "",
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (channel?.hd == true) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if ((channel?.resolutions?.any { it.name.contains("4K") } == true)) "4K" else "HD",
                                        color = MaterialTheme.colorScheme.tertiary,
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Surface(color = if (isLive) Color(0xCCD32F2F) else Color(0x996D4C00), shape = RoundedCornerShape(4.dp)) {
                                    Text(
                                        if (isLive) "直播" else "回看",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            val now = channel?.let { nowMap[it.uuid]?.name }
                            if (isLive && now != null) {
                                Text(
                                    now,
                                    color = Color.White.copy(alpha = 0.75f),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // ---- 底部叠加层 ----
                FadeOverlay(
                    visible = controlsVisible,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000))))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        if (!isLive) {
                            LinearProgressIndicator(
                                progress = { catchupProgress },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { vm.playNeighbor(-1) }) {
                                Icon(Icons.Filled.KeyboardArrowUp, "上一个频道", tint = Color.White)
                            }
                            Text(
                                "换台",
                                color = Color.White.copy(alpha = 0.7f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                            IconButton(onClick = { vm.playNeighbor(1) }) {
                                Icon(Icons.Filled.KeyboardArrowDown, "下一个频道", tint = Color.White)
                            }
                            Spacer(Modifier.weight(1f))
                            if (!isLive) {
                                Surface(onClick = { vm.backToLive() }, color = Color.White.copy(alpha = 0.15f), shape = RoundedCornerShape(16.dp)) {
                                    Text("回到直播", color = Color.White, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
                                }
                                Spacer(Modifier.width(10.dp))
                            }
                            Surface(onClick = { panelTab = 1; panelOpen = true }, color = Color.White.copy(alpha = 0.15f), shape = RoundedCornerShape(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                    Icon(Icons.Filled.Schedule, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("节目单", color = Color.White, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }

            // ---- 侧栏：频道 / 节目单 ----
            if (panelOpen) {
                SidePanel(
                    vm = vm,
                    channels = channels,
                    epgPrograms = epg?.programs ?: emptyList(),
                    epgDate = epgDate,
                    panelTab = panelTab,
                    onTabChange = { panelTab = it },
                    onPlayChannel = { /* vm.play 已切换，保持侧栏打开便于连续换台 */ },
                    onPlayCatchup = { vm.playCatchup(it); panelOpen = false; controlsVisible = true },
                    onClose = { panelOpen = false },
                )
            }
        }
    }
}

@Composable
private fun SidePanel(
    vm: AppViewModel,
    channels: List<Channel>,
    epgPrograms: List<io.github.septrum101.iptv.core.Program>,
    epgDate: String?,
    panelTab: Int,
    onTabChange: (Int) -> Unit,
    onPlayChannel: () -> Unit,
    onPlayCatchup: (String) -> Unit,
    onClose: () -> Unit,
) {
    val current by vm.currentChannel
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .width(330.dp)
            .fillMaxHeight()
            .background(Color(0xF2101014))
            .statusBarsPadding(),
    ) {
        TabRow(selectedTabIndex = panelTab, containerColor = Color.Transparent) {
            Tab(selected = panelTab == 0, onClick = { onTabChange(0) }, text = { Text("频道", color = Color.White) })
            Tab(selected = panelTab == 1, onClick = { onTabChange(1) }, text = { Text("节目单", color = Color.White) })
        }

        when (panelTab) {
            0 -> LazyColumn(state = rememberLazyListState()) {
                items(channels, key = { it.uuid }) { ch ->
                    val isCur = current?.uuid == ch.uuid
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isCur) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable {
                                vm.play(ch)
                                onPlayChannel()
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            ch.num.ifBlank { "—" },
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.width(36.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(ch.name, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            vm.nowMap.value[ch.uuid]?.let {
                                Text("正在播 · ${it.name}", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (isCur) {
                            Text("播放中", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            1 -> Column {
                // 日期切换：前天/昨天/今天/明天
                val dates = remember {
                    val cal = Calendar.getInstance()
                    val fmtFull = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                    (-2..1).map { offset ->
                        val c = cal.clone() as Calendar
                        c.add(Calendar.DAY_OF_MONTH, offset)
                        val label = when (offset) {
                            0 -> "今天"
                            -1 -> "昨天"
                            -2 -> "前天"
                            else -> "明天"
                        }
                        label to fmtFull.format(c.time)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    dates.forEach { (label, date) ->
                        FilterChip(
                            selected = (epgDate ?: dates.firstOrNull { it.first == "今天" }?.second) == date,
                            onClick = { current?.let { vm.loadEpg(it.uuid, date) } },
                            label = { Text(label) },
                        )
                    }
                }
                LazyColumn(state = rememberLazyListState(), modifier = Modifier.weight(1f)) {
                    if (epgPrograms.isEmpty()) {
                        item {
                            Text(
                                "该日暂无节目单",
                                color = Color.White.copy(alpha = 0.5f),
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    items(epgPrograms, key = { "${it.start}-${it.name}" }) { p ->
                        val catchup = p.catchupUrl
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = catchup != null) { catchup?.let(onPlayCatchup) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                fmt.format(Date(p.start * 1000)),
                                color = if (catchup != null) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.6f),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.width(44.dp),
                            )
                            Text(
                                p.name,
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (catchup != null) {
                                Surface(color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f), shape = RoundedCornerShape(4.dp)) {
                                    Text("回看", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                                }
                            }
                        }
                    }
                }
                Surface(onClick = onClose, color = Color.White.copy(alpha = 0.08f), modifier = Modifier.fillMaxWidth()) {
                    Text("收起", color = Color.White, modifier = Modifier.padding(vertical = 10.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
