package io.github.septrum101.iptv.app.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.content.pm.ActivityInfo
import android.os.BatteryManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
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

    // 真全屏：沉浸模式隐藏状态栏/导航栏，刘海屏内容延伸到刘海
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // 播放期间屏幕常亮，退出播放页恢复
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // 24h 时钟（每 20 秒刷新）
    var clockText by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())) }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockText = fmt.format(Date())
            delay(20_000)
        }
    }

    // 电量
    var batteryPct by remember { mutableIntStateOf(-1) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) batteryPct = level * 100 / scale
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        batteryPct = runCatching {
            val sticky = context.registerReceiver(receiver, filter)
            val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) level * 100 / scale else -1
        }.getOrDefault(-1)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    // 界面锁：锁定后隐藏控制层；点击屏幕短暂显示解锁按钮
    var uiLocked by remember { mutableStateOf(false) }

    // 快捷手势：左半屏上下滑调亮度，右半屏调音量（滑动中显示中央指示条）
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var brightness by remember { mutableStateOf(0.5f) } // 窗口级亮度，首次手势时同步系统值
    var volume by remember { mutableStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()) }
    var gestureIndicator by remember { mutableStateOf<Pair<String, Float>?>(null) } // 名称 to 0..1
    var brightnessSynced by remember { mutableStateOf(false) }
    fun syncBrightnessOnce() {
        if (brightnessSynced) return
        (context as? Activity)?.window?.attributes?.screenBrightness?.takeIf { it in 0.01f..1f }?.let { brightness = it }
        brightnessSynced = true
    }

    // 退出确认
    var showExitConfirm by remember { mutableStateOf(false) }
    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            title = { Text("退出应用") },
            text = { Text("确定退出 IPTV Center 吗？将结束播放并清理进程。") },
            confirmButton = {
                TextButton(onClick = {
                    (context as? Activity)?.finishAffinity()
                    kotlin.system.exitProcess(0)
                }) { Text("退出") }
            },
            dismissButton = { TextButton(onClick = { showExitConfirm = false }) { Text("取消") } },
        )
    }
    var lockHintVisible by remember { mutableStateOf(false) }
    LaunchedEffect(lockHintVisible, uiLocked) {
        if (lockHintVisible && uiLocked) {
            delay(3_000)
            lockHintVisible = false
        }
    }
    var showSettings by remember { mutableStateOf(false) }
    val showClock = vm.settings.value.showClock
    val showBattery = vm.settings.value.showBattery

    // 电视配对码：生成后大字展示并倒计时
    var tvCode by remember { mutableStateOf<String?>(null) }
    var tvCodeLeft by remember { mutableIntStateOf(0) }
    var tvCodeErr by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tvCode) {
        while (tvCodeLeft > 0) {
            delay(1_000)
            tvCodeLeft -= 1
            if (tvCodeLeft <= 0) tvCode = null
        }
    }
    val url by vm.playUrl
    val channel by vm.currentChannel
    val epg by vm.epg.collectAsState()
    val channels by vm.channels.collectAsState()
    val nowMap by vm.nowMap.collectAsState()
    val isLive by vm.isLive

    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var panelOpen by remember { mutableStateOf(false) }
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
        vm.loadEpg(uuid, null)
    }
    LaunchedEffect(channel?.uuid) {
        channel?.let { vm.loadEpg(it.uuid, null) }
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

    // 控制层 4 秒自动隐藏（锁定时也隐藏）
    LaunchedEffect(controlsVisible, playerError, buffering, panelOpen, uiLocked) {
        if (controlsVisible && playerError == null && !buffering && !panelOpen && !uiLocked) {
            delay(4000)
            controlsVisible = false
        }
    }

    BackHandler {
        when {
            uiLocked -> uiLocked = false
            panelOpen -> panelOpen = false
            !isLive -> vm.backToLive()
            else -> showExitConfirm = true
        }
    }

    fun retry() {
        val u = url ?: return
        player?.let { PlayerFactory.switchTo(it, u, isLive) }
        playerError = null
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Box(modifier = Modifier.fillMaxSize()) {
            // ---- 播放区域（满屏，面板浮于其上）----
            // 点击任意空白处：弹出侧栏菜单（含控制层）；菜单已开则点空白收起。
            // 锁定时忽略。回看时长按：2 倍速，松开恢复。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(uiLocked) {
                        // 左半屏上下滑=亮度，右半屏=音量；锁定时禁用
                        var dragSide: Int? = null // 0=亮度 1=音量
                        detectVerticalDragGestures(
                            onDragStart = { offset ->
                                dragSide = if (!uiLocked) {
                                    syncBrightnessOnce()
                                    if (offset.x < size.width / 2f) 0 else 1
                                } else null
                            },
                            onDragEnd = { dragSide = null; gestureIndicator = null },
                            onDragCancel = { dragSide = null; gestureIndicator = null },
                            onVerticalDrag = { _, dragAmount ->
                                val side = dragSide ?: return@detectVerticalDragGestures
                                val delta = -dragAmount / size.height // 上滑为正
                                if (side == 0) {
                                    brightness = (brightness + delta * 1.5f).coerceIn(0.05f, 1f)
                                    (context as? Activity)?.window?.let { w ->
                                        w.attributes = w.attributes.also { it.screenBrightness = brightness }
                                    }
                                    gestureIndicator = "亮度" to brightness
                                } else {
                                    volume = (volume + delta * maxVolume * 1.5f).coerceIn(0f, maxVolume.toFloat())
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume.toInt(), 0)
                                    gestureIndicator = "音量" to volume / maxVolume
                                }
                            },
                        )
                    }
                    .pointerInput(isLive, url, uiLocked) {
                        var tapX = Float.NaN
                        detectTapGestures(
                            onTap = {
                                if (holdHandled) {
                                    holdHandled = false
                                    return@detectTapGestures
                                }
                                if (uiLocked) {
                                    lockHintVisible = true // 点击仅短暂亮出解锁按钮
                                    return@detectTapGestures
                                }
                                if (panelOpen) {
                                    // 浮层模式：面板外的点击一律收起（面板自身区域不会传到此处）
                                    panelOpen = false
                                    controlsVisible = false
                                } else {
                                    // 打开面板，停留在上次退出的层级（频道列表/节目单）
                                    panelOpen = true
                                    controlsVisible = true
                                }
                            },
                            onPress = { offset ->
                                tapX = offset.x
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

                // 手势指示条（亮度/音量调节中显示）
                gestureIndicator?.let { (name, pct) ->
                    Surface(
                        color = Color(0xCC101014),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.align(Alignment.Center),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).width(200.dp),
                        ) {
                            Text(
                                "$name ${(pct * 100).toInt()}%",
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Spacer(Modifier.height(8.dp))
                            // 自绘进度条（M3 LinearProgressIndicator 轨道末端自带 stop 圆点，去掉）
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color.White.copy(alpha = 0.2f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(pct)
                                        .fillMaxHeight()
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                        }
                    }
                }

                // 缓冲中：频道名 + 加载动画，避免纯黑屏
                if (buffering && playerError == null && url != null) {
                    Box(
                        Modifier.fillMaxSize().background(Color(0x66000000)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(42.dp))
                            Spacer(Modifier.height(14.dp))
                            Text(channel?.name ?: "", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text("正在缓冲…", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
                        }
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
                                Surface(onClick = { panelOpen = true }, shape = RoundedCornerShape(20.dp)) {
                                    Text("看回看", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }

                // ---- 顶部叠加层（锁定或面板打开时隐藏：信息已在面板内，且避免与面板重叠）----
                FadeOverlay(
                    visible = controlsVisible && !uiLocked && !panelOpen,
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { showExitConfirm = true }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "退出", tint = Color.White)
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
                        Spacer(Modifier.weight(1f))
                    }
                }

                // 右上角常驻：单色电量（可关）+ 24h 时钟（可关）
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    if (showBattery && batteryPct >= 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.BatteryFull, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("$batteryPct%", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    if (showClock) {
                        Text(clockText, color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                    }
                }

                // 右下角：设置 + 锁定，仅在频道菜单打开时显示
                FadeOverlay(
                    visible = panelOpen && !uiLocked, // 面板开着即显示（无论频道列表级还是节目单级）
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            onClick = { showSettings = true },
                            color = Color(0x66000000),
                            shape = RoundedCornerShape(50),
                        ) {
                            Icon(Icons.Filled.Settings, "设置", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Surface(
                            onClick = {
                                uiLocked = true
                                controlsVisible = false
                                panelOpen = false
                            },
                            color = Color(0x66000000),
                            shape = RoundedCornerShape(50),
                        ) {
                            // 图标即状态：未锁定显示开锁图标
                            Icon(Icons.Filled.LockOpen, "未锁定，点击锁定", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
                        }
                    }
                }

                // 锁定时：点击屏幕短暂亮出解锁按钮（3 秒后自动隐藏）
                FadeOverlay(
                    visible = uiLocked && lockHintVisible,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp),
                ) {
                    Surface(
                        onClick = {
                            uiLocked = false
                            lockHintVisible = false
                            controlsVisible = true
                        },
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(50),
                    ) {
                        Icon(Icons.Filled.Lock, "已锁定，点击解锁", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
                    }
                }

                // 设置弹窗：深色卡片式，连接 / 显示 分组
                if (showSettings) {
                    var serverInput by remember { mutableStateOf(vm.settings.value.serverUrl) }
                    var tokenInput by remember { mutableStateOf(vm.settings.value.token) }
                    var tokenVisible by remember { mutableStateOf(false) }
                    var clockToggle by remember { mutableStateOf(showClock) }
                    var batteryToggle by remember { mutableStateOf(showBattery) }
                    // 文本改动防抖 800ms 自动保存（开关即时保存）
                    LaunchedEffect(serverInput, tokenInput) {
                        kotlinx.coroutines.delay(800)
                        val cur = vm.settings.value
                        if (serverInput.isNotBlank() && tokenInput.isNotBlank() &&
                            (serverInput.trim() != cur.serverUrl || tokenInput.trim() != cur.token)
                        ) {
                            vm.saveConnection(serverInput, tokenInput)
                        }
                    }
                    androidx.compose.ui.window.Dialog(onDismissRequest = { showSettings = false }) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xF21C1C24),
                            modifier = Modifier.width(380.dp).imePadding(),
                        ) {
                            Column(
                                Modifier
                                    .verticalScroll(androidx.compose.foundation.rememberScrollState())
                                    .padding(horizontal = 22.dp, vertical = 16.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Settings, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("设置", color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    androidx.compose.material3.IconButton(onClick = { showSettings = false }) {
                                        Icon(Icons.Filled.Close, "关闭", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                                    }
                                }
                                Spacer(Modifier.height(10.dp))

                                Text("连接", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(8.dp))
                                val fieldColors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    cursorColor = MaterialTheme.colorScheme.primary,
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                                    focusedLabelColor = MaterialTheme.colorScheme.primary,
                                    unfocusedLabelColor = Color.White.copy(alpha = 0.55f),
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                )
                                OutlinedTextField(
                                    value = serverInput,
                                    onValueChange = { serverInput = it },
                                    label = { Text("服务器地址", style = MaterialTheme.typography.bodySmall) },
                                    placeholder = { Text("http://10.0.0.249:8888", color = Color.White.copy(alpha = 0.3f), style = MaterialTheme.typography.bodySmall) },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall,
                                    colors = fieldColors,
                                    modifier = Modifier.fillMaxWidth().height(52.dp),
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = tokenInput,
                                    onValueChange = { tokenInput = it },
                                    label = { Text("设备令牌", style = MaterialTheme.typography.bodySmall) },
                                    placeholder = { Text("iptv-…", color = Color.White.copy(alpha = 0.3f), style = MaterialTheme.typography.bodySmall) },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall,
                                    visualTransformation = if (tokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        androidx.compose.material3.IconButton(onClick = { tokenVisible = !tokenVisible }) {
                                            Icon(
                                                if (tokenVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                                if (tokenVisible) "隐藏令牌" else "显示令牌",
                                                tint = Color.White.copy(alpha = 0.7f),
                                                modifier = Modifier.size(15.dp),
                                            )
                                        }
                                    },
                                    colors = fieldColors,
                                    modifier = Modifier.fillMaxWidth().height(52.dp),
                                )
                                Spacer(Modifier.height(14.dp))

                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Text("电视", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "在电视端登录页输入配对码即可登录",
                                        color = Color.White.copy(alpha = 0.5f),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    androidx.compose.material3.OutlinedButton(onClick = {
                                        android.util.Log.d("TVPair", "generate clicked")
                                        gestureScope.launch {
                                            vm.repo.tvCode()
                                                .onSuccess {
                                                    android.util.Log.d("TVPair", "ok code=${it.code}")
                                                    tvCodeErr = null
                                                    tvCode = it.code
                                                    tvCodeLeft = it.expiresInSeconds
                                                }
                                                .onFailure {
                                                    android.util.Log.e("TVPair", "failed", it)
                                                    tvCodeErr = it.message ?: it.toString()
                                                }
                                        }
                                    }) {
                                        Text("生成配对码", style = MaterialTheme.typography.labelSmall)
                                    }
                                    tvCodeErr?.let {
                                        Text("生成失败：$it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                if (tvCode != null) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    ) {
                                        Text(
                                            tvCode!!.chunked(3).joinToString(" "),
                                            color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.headlineMedium,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 8.sp,
                                        )
                                        Text(
                                            "%d 秒内有效 · 一次性使用".format(tvCodeLeft),
                                            color = Color.White.copy(alpha = 0.5f),
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(14.dp))

                                Text("显示", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Icon(Icons.Filled.Schedule, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("24 小时时间", color = Color.White, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                    Switch(checked = clockToggle, onCheckedChange = {
                                        clockToggle = it
                                        vm.saveDisplay(it, batteryToggle)
                                    }, modifier = Modifier.scale(0.75f))
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Icon(Icons.Filled.BatteryFull, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("电量", color = Color.White, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                    Switch(checked = batteryToggle, onCheckedChange = {
                                        batteryToggle = it
                                        vm.saveDisplay(clockToggle, it)
                                    }, modifier = Modifier.scale(0.75f))
                                }
                            }
                        }
                    }
                }

                // ---- 底部叠加层（锁定时隐藏）----
                FadeOverlay(
                    visible = controlsVisible && !uiLocked,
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
                            Spacer(Modifier.weight(1f))
                            if (!isLive) {
                                Surface(onClick = { vm.backToLive() }, color = Color.White.copy(alpha = 0.15f), shape = RoundedCornerShape(16.dp)) {
                                    Text("回到直播", color = Color.White, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
                                }
                                Spacer(Modifier.width(10.dp))
                            }
                            // 锁屏：锁定后隐藏所有控制层，点击不再唤出
                        }
                    }
                }
            }

            // ---- 左侧：频道面板（唯一面板；常驻组合滑出动画，保留浏览状态）----
            // 节目单是"播放中"频道的下一级：panelTab 0=频道列表 1=节目单
            val slideOut by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (panelOpen) 0f else 1f,
                animationSpec = androidx.compose.animation.core.tween(220),
                label = "panelSlide",
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .padding(start = 44.dp) // 内缩避开系统边缘控件
                    .graphicsLayer {
                        // 滑出后移到屏幕左外，点击不会再落在面板上
                        translationX = -(size.width + 100f) * slideOut
                        alpha = 1f - slideOut
                    },
            ) {
                ChannelPanel(
                    vm = vm,
                    channels = channels,
                    panelOpen = panelOpen,
                    epgPrograms = epg?.programs ?: emptyList(),
                    onPlayChannel = { /* vm.play 已切换，保持面板打开便于连续换台 */ },
                    onPlayCatchup = { vm.playCatchup(it); panelOpen = false; controlsVisible = true },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelPanel(
    vm: AppViewModel,
    channels: List<Channel>,
    panelOpen: Boolean,
    epgPrograms: List<io.github.septrum101.iptv.core.Program>,
    onPlayChannel: () -> Unit,
    onPlayCatchup: (String) -> Unit,
) {
    val current by vm.currentChannel
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val channelListState = rememberLazyListState()

    Column(
        modifier = Modifier
            .width(648.dp)
            .fillMaxHeight()
            .background(Color(0xB3101014))
            .statusBarsPadding(),
    ) {
        Row(modifier = Modifier.weight(1f)) {
            // ---- 左：分类窄列（常驻）----
            // 分类列固定顺序：全部 → 央视 → 4K → 卫视 → 本地 → 其他（未知的排后面）
            val byCat = remember(channels) { channels.groupBy { it.category.ifBlank { "其他" } } }
            val grouped = remember(byCat) {
                val order = listOf("央视", "4K", "卫视", "本地", "其他")
                order.filter { byCat.containsKey(it) }.map { it to byCat[it]!! } +
                    byCat.filterKeys { it !in order }.map { it.key to it.value }
            }
            // 收藏组（用户自定义，服务端按令牌持久化）固定排在"全部"之后
            val favList = remember(channels) { channels.filter { it.favorite } }
            val cats = remember(grouped, favList) { listOf("全部" to channels, "收藏" to favList) + grouped }
            var catSelected by remember { mutableStateOf<String?>(null) } // null = 全部
            val shown = cats.firstOrNull { it.first == (catSelected ?: "全部") }?.second ?: channels
            val sorted = remember(shown) {
                shown.sortedBy { it.num.toIntOrNull() ?: Int.MAX_VALUE }
            }

            // 面板打开瞬间定位到当前播放的频道；若当前分类不含该频道，
            // 自动切到它所属的分类（未知分类兜底回"全部"）再定位。
            LaunchedEffect(panelOpen) {
                if (panelOpen) {
                    val cur = current ?: return@LaunchedEffect
                    val cat = cur.category.ifBlank { "其他" }
                    val listNow = catSelected?.let { byCat[it] } ?: channels
                    if (listNow.none { it.uuid == cur.uuid }) {
                        // 切到所属分类；不在已知分类里则回"全部"（永远包含）
                        catSelected = byCat.keys.firstOrNull { it == cat }
                        kotlinx.coroutines.delay(50) // 等 catSelected 重组生效
                    }
                    // 滚动目标现场计算，不依赖 remember(sorted) 的重组时序
                    val target = (catSelected?.let { byCat[it] } ?: channels)
                        .sortedBy { it.num.toIntOrNull() ?: Int.MAX_VALUE }
                    val idx = target.indexOfFirst { it.uuid == cur.uuid }
                    if (idx > 0) channelListState.scrollToItem(idx)
                }
            }

            LazyColumn(modifier = Modifier.width(56.dp).fillMaxHeight()) {
                items(cats, key = { it.first }) { (cat, _) ->
                    val active = cat == (catSelected ?: "全部")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.Transparent)
                            .clickable { catSelected = if (cat == "全部") null else cat }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            cat,
                            color = if (active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }

            // ---- 右：频道列表 ⇄ 节目单（当前频道的下一级）----
            // 中列：频道列表（点任意频道即换台，节目单跟随）
                    // ---- 二级：频道列表（按频道号排序，常驻）----
                    LazyColumn(state = channelListState, modifier = Modifier.width(184.dp).fillMaxHeight()) {
                        if (shown === favList && favList.isEmpty()) {
                            item {
                                Text(
                                    "长按频道添加收藏",
                                    color = Color.White.copy(alpha = 0.4f),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                )
                            }
                        }
                        items(sorted, key = { it.uuid }) { ch ->
                            val isCur = current?.uuid == ch.uuid
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isCur) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                                    .combinedClickable(
                                        onClick = {
                                            vm.play(ch)
                                            onPlayChannel()
                                        },
                                        onLongClick = {
                                            vm.toggleFavorite(ch)
                                            android.widget.Toast.makeText(
                                                ctx,
                                                if (ch.favorite) "已取消收藏 · ${ch.name}" else "已收藏 · ${ch.name}",
                                                android.widget.Toast.LENGTH_SHORT,
                                            ).show()
                                        },
                                    )
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    ch.num.ifBlank { "—" },
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.width(36.dp),
                                )
                                Column(Modifier.weight(1f)) {
                                    // 收藏以字体颜色强调（tertiary），不加星标图标——不占宽度、长台名不截断
                                    Text(
                                        ch.name,
                                        color = when {
                                            isCur -> MaterialTheme.colorScheme.primary
                                            ch.favorite -> MaterialTheme.colorScheme.tertiary
                                            else -> Color.White
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    vm.nowMap.value[ch.uuid]?.let {
                                        Text(it.name, color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                // 分辨率角标：4K / HD（超清档）；标清不标
                                when {
                                    ch.resolutions.any { it.name.contains("4K") } -> "4K"
                                    ch.resolutions.any { it.name.contains("超清") || it.name.contains("高清") } -> "HD"
                                    else -> null
                                }?.let { badge ->
                                    Surface(color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f), shape = RoundedCornerShape(4.dp)) {
                                        Text(badge, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                                    }
                                }
                            }
                        }
                    }
                // 右列：当前频道节目单（常驻，换台自动跟随）
                EpgContent(
                    vm = vm,
                    epgPrograms = epgPrograms,
                    panelOpen = panelOpen,
                    onPlayCatchup = onPlayCatchup,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

@Composable
private fun EpgContent(
    vm: AppViewModel,
    epgPrograms: List<io.github.septrum101.iptv.core.Program>,
    panelOpen: Boolean,
    onPlayCatchup: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current by vm.currentChannel
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    // 分钟级时钟：驱动"正在播"行的实时高亮迁移
    var nowSec by remember { mutableStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            nowSec = System.currentTimeMillis() / 1000
        }
    }

    Row(modifier = modifier) {
        // 双栏级联 —— 左侧当日节目（默认今天并定位正在播），右侧窄日期列；
        // 切换日期时节目列表从日期列左边缘继续向左推出
        // 日期列顺序：明天（预告）、今天、昨天、前天 … 往前 7 天（服务端回看窗口）
        val dates = remember {
            val cal = Calendar.getInstance()
            val fmtFull = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
            val fmtShort = SimpleDateFormat("M/d", Locale.getDefault())
            val weekNames = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
            fun triple(offset: Int, label: String? = null): Triple<String, String, String> {
                val c = cal.clone() as Calendar
                c.add(Calendar.DAY_OF_MONTH, offset)
                val short = fmtShort.format(c.time)
                return Triple(
                    label ?: short,
                    fmtFull.format(c.time),
                    weekNames[c.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY],
                )
            }
            listOf(triple(1, "明天")) + (0 downTo -7).map { off ->
                triple(off, when (off) { 0 -> "今天"; -1 -> "昨天"; -2 -> "前天"; else -> null })
            }
        }
        // 当前选中日期；null = 今天（默认）。换台重置回今天。
        var dateSelected by remember(current?.uuid) { mutableStateOf<String?>(null) }
        val todayFull = dates[1].second
        val sel = dateSelected ?: todayFull
        val progListState = rememberLazyListState()

        // 日期变化即加载（null=今天）
        LaunchedEffect(current?.uuid, dateSelected) {
            current?.let { vm.loadEpg(it.uuid, dateSelected) }
        }

        // 面板打开期间每 30 秒重拉当前日期（配合服务端按需刷新，回看角标分钟级出现）
        LaunchedEffect(current?.uuid, sel) {
            while (true) {
                kotlinx.coroutines.delay(30_000)
                current?.let { vm.loadEpg(it.uuid, sel) }
            }
        }

        // 定位到正在播放的节目：面板打开边沿 + 换台时触发（与频道列表定位对齐）；
        // 面板开着时的轮询刷新、用户浏览不会重定位。
        LaunchedEffect(panelOpen, sel, current?.uuid) {
            if (panelOpen && sel == todayFull) {
                // 等待「当前频道」的节目数据：轮询读 VM 的 StateFlow（快照体系追踪不到
                // Compose 参数，之前 snapshotFlow 读到的始终是启动时捕获的旧列表）
                val uuid = current?.uuid
                val ready = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    while (!(vm.epgChannel.value == uuid && !vm.epg.value?.programs.isNullOrEmpty())) {
                        kotlinx.coroutines.delay(100)
                    }
                    true
                } == true
                kotlinx.coroutines.delay(50) // 等列表布局
                val programs = vm.epg.value?.programs ?: emptyList()
                if (ready) {
                    val now = System.currentTimeMillis() / 1000
                    var idx = programs.indexOfFirst { it.start <= now && now < it.end }
                    if (idx < 0) idx = programs.indexOfFirst { it.start > now } // 跨日/休台：定位到下一条将播
                    if (idx >= 0) progListState.scrollToItem(idx) // 列表为倒序，idx=0（最新条）同样是有效定位
                }
            }
        }

        Row(modifier = Modifier.weight(1f)) {
            // ---- 左：当日节目列表（从日期列左边缘推出）----
            AnimatedContent(
                targetState = sel,
                transitionSpec = {
                    (slideInHorizontally { it } togetherWith slideOutHorizontally { -it })
                },
                modifier = Modifier.weight(1f),
                label = "epg-programs",
            ) { d ->
                val meta = dates.firstOrNull { it.second == d }
                Column(modifier = Modifier.fillMaxSize()) {
                    // 完整日期信息集中在左栏头部
                    Text(
                        "${meta?.first ?: ""} · ${meta?.second ?: ""} ${meta?.third ?: ""}",
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (epgPrograms.isEmpty()) {
                        android.util.Log.d("EPGDBG", "EMPTY RENDER sel=$sel dateSelected=$dateSelected channel=${current?.name}")
                    }
                    LazyColumn(state = progListState, modifier = Modifier.weight(1f)) {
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
                            val playing = p.start <= nowSec && nowSec < p.end
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (playing) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                                    .clickable(enabled = catchup != null) { catchup?.let(onPlayCatchup) }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    fmt.format(Date(p.start * 1000)),
                                    color = if (playing || catchup != null) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.6f),
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.width(42.dp),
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
                }
            }

            // ---- 右：日期窄列（仅短标签；固定 9 项不满屏，禁用拖动避免多余滚动）----
            LazyColumn(modifier = Modifier.width(84.dp).fillMaxHeight(), userScrollEnabled = false) {
                items(dates, key = { it.second }) { (label, date, _) ->
                    val active = date == sel
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.Transparent)
                            .clickable { dateSelected = date }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            label,
                            color = if (active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
