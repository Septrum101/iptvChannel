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
import androidx.compose.foundation.systemGestureExclusion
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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


/** Full-screen player: an in-house control overlay, the channel/schedule side panel and the settings panel. */
@Composable
fun PlayerScreen(vm: AppViewModel, uuid: String, onExit: () -> Unit, onLogout: () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val activity = context as? Activity
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    // True full screen: immersive mode hides the status/navigation bars and content extends under the notch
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
        // Keep the screen on while playing; restored when leaving the player
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // 24h clock (refreshed every 20 seconds)
    var clockText by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())) }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockText = fmt.format(Date())
            delay(20_000)
        }
    }

    // Battery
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

    // UI lock: locked hides the controls; a tap on the screen briefly shows the unlock button
    var uiLocked by remember { mutableStateOf(false) }

    // Quick gestures: a vertical swipe on the left half adjusts brightness, on the right half volume (a central indicator shows while swiping)
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var brightness by remember { mutableStateOf(0.5f) } // window-level brightness, synced with the system value on the first gesture
    var volume by remember { mutableStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()) }
    var gestureIndicator by remember { mutableStateOf<Pair<String, Float>?>(null) } // name to 0..1
    var brightnessSynced by remember { mutableStateOf(false) }
    fun syncBrightnessOnce() {
        if (brightnessSynced) return
        (context as? Activity)?.window?.attributes?.screenBrightness?.takeIf { it in 0.01f..1f }?.let { brightness = it }
        brightnessSynced = true
    }

    // Exit confirmation
    var showExitConfirm by remember { mutableStateOf(false) }
    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            title = { Text("退出应用") },
            text = { Text("确定退出 IPTV Center 吗？") },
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
    var speedActive by remember { mutableStateOf(false) } // holding for 2x
    var autoRetries by remember { mutableStateOf(0) } // stream-recovery attempts (reset on READY)
    var holdHandled by remember { mutableStateOf(false) } // suppresses the click that follows a long press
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

    // Player state listener
    DisposableEffect(player) {
        val p = player
        if (p == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                android.util.Log.d("IPTVDBG", "state=$playbackState(${when(playbackState){1->"IDLE";2->"BUFFERING";3->"READY";4->"ENDED";else->"?"}}) ch=${url ?: "-"}")
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) { playerError = null; autoRetries = 0 }
            }

            override fun onPlayerError(error: PlaybackException) {
                android.util.Log.w("IPTVDBG", "playerError code=${error.errorCodeName} cause=${error.cause?.javaClass?.simpleName}:${error.cause?.message}")
                // Stream recovery: the first 2 attempts reconnect at once; after that there is no immediate
                // reconnect (so an error -> reconnect -> error loop cannot hammer the server) and the watchdog
                // keeps reconnecting on its back-off schedule (12/30/60s); it never gives up
                val u: String? = url
                if (u != null && autoRetries < 2) {
                    autoRetries++
                    playerError = null
                    PlayerFactory.switchTo(p, u, isLive)
                    return
                }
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

    // Playback-stall watchdog: a silent stream loss takes two forms: (1) stuck in BUFFERING (the
    // spinner turns forever while the server no longer has a session) and (2) stuck in READY/IDLE
    // (a frozen picture, without even an onPlayerError). Streams with playWhenReady are watched:
    // while playing, both position and buffered must freeze, while buffering only buffered, before
    // the stream is declared dead, so slow decoding (position stuck while data still arrives) is
    // not killed by mistake; paused playback is not watched.
    // Reconnects never give up but back off exponentially: the more failures in a row, the longer
    // the wait (12s -> 30s -> 60s at most), reset on READY. The old hard cap of 5 attempts gave up
    // for good after a weak-network window (measured: the host network recovered after 60s and the
    // player had already quit).
    LaunchedEffect(url) {
        val u = url ?: return@LaunchedEffect
        var stagnant = 0
        var lastMark = -1L
        var lastBuf = -1L
        while (true) {
            kotlinx.coroutines.delay(3000)
            val p = player ?: break
            if (!p.playWhenReady) { stagnant = 0; lastMark = -1L; lastBuf = -1L; continue }
            val mark = if (p.isPlaying) p.currentPosition else p.bufferedPosition
            val frozen = mark == lastMark && p.bufferedPosition == lastBuf
            stagnant = if (frozen) stagnant + 1 else 0
            android.util.Log.d("IPTVDBG", "wd tick state=${p.playbackState} playing=${p.isPlaying} pos=${p.currentPosition} buf=${p.bufferedPosition} frozen=$frozen stagnant=$stagnant retries=$autoRetries")
            lastMark = mark
            lastBuf = p.bufferedPosition
            val threshold = when { autoRetries >= 6 -> 20; autoRetries >= 3 -> 10; else -> 4 }
            if (stagnant >= threshold) {
                android.util.Log.w("IPTVDBG", "wd TRIGGER reconnect (frozen ${threshold*3}s) pos=${p.currentPosition} buf=${p.bufferedPosition} retry=$autoRetries")
                autoRetries++
                PlayerFactory.switchTo(p, u, isLive)
                stagnant = 0
            }
        }
    }

    // Catch-up seek bar + time labels (elapsed / total)
    var catchupPosMs by remember { mutableStateOf(0L) }
    var catchupDurMs by remember { mutableStateOf(0L) }
    // Seek bar dragging: the central time indicator shows while dragging; releasing seeks
    var scrubbing by remember { mutableStateOf(false) }
    var scrubMs by remember { mutableStateOf(0L) }
    LaunchedEffect(isLive, url) {
        catchupProgress = 0f
        catchupPosMs = 0L
        catchupDurMs = 0L
        while (!isLive) {
            val p = player
            if (p != null) {
                catchupPosMs = p.currentPosition
                if (p.duration > 0) { // without ENDLIST from upstream the duration is not resolved (the server now appends ENDLIST); the position time still runs
                    catchupProgress = (p.currentPosition.toFloat() / p.duration).coerceIn(0f, 1f)
                    catchupDurMs = p.duration
                }
            }
            delay(1000)
        }
    }

    // Reset the speed state when the programme/channel changes
    LaunchedEffect(url) {
        speedActive = false
        holdHandled = false
    }

    // The controls hide by themselves after 4 seconds (also while locked; not while the seek bar is being dragged)
    LaunchedEffect(controlsVisible, playerError, buffering, panelOpen, uiLocked, scrubbing) {
        if (controlsVisible && playerError == null && !buffering && !panelOpen && !uiLocked && !scrubbing) {
            delay(4000)
            controlsVisible = false
        }
    }

    BackHandler {
        when {
            uiLocked -> uiLocked = false
            showSettings -> showSettings = false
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
            // ---- Playback area (full screen; the panels float above it) ----
            // A tap anywhere on it opens the side panel menu (controls included); with the menu already
            // open, a tap on empty space closes it. Ignored while locked. On catch-up, holding = 2x speed,
            // released = back to normal.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(uiLocked) {
                        // A vertical swipe on the left half = brightness, on the right half = volume; disabled while locked
                        var dragSide: Int? = null // 0 = brightness, 1 = volume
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
                                val delta = -dragAmount / size.height // swiping up is positive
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
                                    lockHintVisible = true // a tap only flashes the unlock button
                                    return@detectTapGestures
                                }
                                if (panelOpen) {
                                    // Overlay mode: any tap outside the panels closes them (the panels' own area never reaches this)
                                    panelOpen = false
                                    controlsVisible = false
                                } else {
                                    // Open the panel at the level it was last closed on (channel list / schedule)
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

                // Gesture indicator (shown while adjusting brightness/volume)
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
                            // In-house seek bar (the M3 LinearProgressIndicator track ends in a stop dot; dropped)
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

                // Dragging catch-up progress: central time indicator (the same language as the volume/brightness gesture indicator)
                if (scrubbing && catchupDurMs > 0) {
                    Surface(
                        color = Color(0xCC101014),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.align(Alignment.Center),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp),
                        ) {
                            Text(
                                formatPlaybackMs(scrubMs),
                                color = Color.White,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "共 ${formatPlaybackMs(catchupDurMs)}",
                                color = Color.White.copy(alpha = 0.5f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                }

                // Buffering: channel name + spinner, so the screen is not plain black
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

                // Hold-for-2x indicator (at the top, clear of the picture)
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

                // Error state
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

                // ---- Top overlay (hidden while locked or with a panel open: the panel already shows the information and would overlap) ----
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

                // Top-right column. The battery (optional) and 24h clock (optional) are always there;
                // one slot below them holds the lock control: "settings + lock" while the channel
                // panel is open, and the unlock button a tap brings up while locked — same place
                // either way. Bottom-right is the playback bar's: there these sat on top of the
                // catch-up bar's "back to live" button.
                // Material3 gives a clickable surface a touch target of at least this size; the 34dp
                // circle is centred inside it, so the rows below give up that inset at the end to
                // put the circle's edge where the clock's text edge is
                val buttonTouchInset = ((LocalMinimumInteractiveComponentSize.current - 34.dp) / 2).coerceAtLeast(0.dp)
                Column(
                    modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding(),
                    horizontalAlignment = Alignment.End,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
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

                    // Settings + lock: only while the channel panel is open, unlocked and the
                    // settings panel is closed
                    // In the system's back-gesture strip at the screen edge: a press on them that
                    // drifts a little must not turn into Back
                    FadeOverlay(
                        visible = panelOpen && !uiLocked && !showSettings,
                        modifier = Modifier.padding(end = 12.dp - buttonTouchInset, bottom = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.systemGestureExclusion()) {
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
                                // the icon is the state: unlocked shows the open padlock
                                Icon(Icons.Filled.LockOpen, "未锁定，点击锁定", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
                            }
                        }
                    }

                    // While locked, a tap brings the unlock button up for 3s, where the lock icon was
                    FadeOverlay(
                        visible = uiLocked && lockHintVisible,
                        modifier = Modifier.padding(end = 12.dp - buttonTouchInset, bottom = 8.dp),
                    ) {
                        Surface(
                            onClick = {
                                uiLocked = false
                                lockHintVisible = false
                                controlsVisible = true
                            },
                            modifier = Modifier.systemGestureExclusion(),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(50),
                        ) {
                            Icon(Icons.Filled.Lock, "已锁定，点击解锁", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
                        }
                    }
                }

                // ---- Bottom overlay (hidden while locked or with the settings panel open; on catch-up the panel lifts its bottom to make room) ----
                FadeOverlay(
                    visible = controlsVisible && !uiLocked && !showSettings,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000))))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        if (!isLive) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            ) {
                                Text(
                                    formatPlaybackMs(catchupPosMs),
                                    color = Color.White.copy(alpha = 0.85f),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Spacer(Modifier.width(8.dp))
                                Scrubber(
                                    fraction = catchupProgress,
                                    onScrub = {
                                        scrubbing = true
                                        scrubMs = (it * catchupDurMs).toLong()
                                    },
                                    onScrubEnd = { f ->
                                        scrubbing = false
                                        if (catchupDurMs > 0) player?.seekTo((f * catchupDurMs).toLong())
                                    },
                                    onScrubCancel = { scrubbing = false },
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    formatPlaybackMs(catchupDurMs),
                                    color = Color.White.copy(alpha = 0.7f),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.weight(1f))
                            if (!isLive) {
                                Surface(onClick = { vm.backToLive() }, color = Color.White.copy(alpha = 0.15f), shape = RoundedCornerShape(16.dp)) {
                                    Text("回到直播", color = Color.White, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
                                }
                                Spacer(Modifier.width(10.dp))
                            }
                            // Screen lock: locked hides every control layer and taps no longer bring them back
                        }
                    }
                }
            }

            // ---- Left: channel panel (always composed, slides in and out; keeps the browsing state) ----
            // The schedule is the level below the "playing" channel; while the settings panel is open the
            // channel panel slides out of the way and slides back when it closes.
            // On catch-up the bottom control bar carries progress / back to live: the panel lifts its
            // bottom to leave the full width (same 220ms timing)
            val slideOut by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (panelOpen && !showSettings) 0f else 1f,
                animationSpec = androidx.compose.animation.core.tween(220),
                label = "panelSlide",
            )
            val catchupLift = 76.dp // height of the bottom control bar
            val panelLift by androidx.compose.animation.core.animateDpAsState(
                targetValue = if (panelOpen && !isLive) catchupLift else 0.dp,
                animationSpec = androidx.compose.animation.core.tween(220),
                label = "panelLift",
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .padding(start = 44.dp) // inset to clear the system's edge controls
                    .padding(bottom = panelLift)
                    .graphicsLayer {
                        // Once slid out it is moved beyond the screen's left edge, so taps no longer land on the panel
                        translationX = -(size.width + 100f) * slideOut
                        alpha = 1f - slideOut
                    },
            ) {
                ChannelPanel(
                    vm = vm,
                    channels = channels,
                    panelOpen = panelOpen,
                    epgPrograms = epg?.programs ?: emptyList(),
                    onPlayChannel = { /* vm.play has already switched; the panel stays open for further zapping */ },
                    onPlayCatchup = { vm.playCatchup(it); panelOpen = false; controlsVisible = true },
                    // Both panel lists are centred against the viewport as lifted for the catch-up
                    // bar, and keep that viewport while the lift is still animating in
                    bottomLift = if (isLive) 0.dp else catchupLift,
                    bottomLiftPending = if (panelOpen && !isLive) catchupLift - panelLift else 0.dp,
                )
            }

            // ---- Right: settings panel (a second-level surface; a tap on the scrim or Back collapses it) ----
            FadeOverlay(visible = showSettings, modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x66000000))
                        .pointerInput(Unit) { detectTapGestures { showSettings = false } },
                )
            }
            SettingsPanel(
                vm = vm,
                open = showSettings,
                tvMode = false,
                onClose = { showSettings = false },
                onLogout = onLogout,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}
