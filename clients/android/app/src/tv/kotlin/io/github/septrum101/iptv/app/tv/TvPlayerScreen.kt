package io.github.septrum101.iptv.app.tv

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
import io.github.septrum101.iptv.app.ui.ChannelPanel
import io.github.septrum101.iptv.app.ui.FadeOverlay
import io.github.septrum101.iptv.app.ui.Scrubber
import io.github.septrum101.iptv.app.ui.SettingsPanel
import io.github.septrum101.iptv.app.ui.formatPlaybackMs
import io.github.septrum101.iptv.core.PlayerFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * TV full-screen player: the same UI as the phone's PlayerScreen (ChannelPanel/EpgContent are
 * shared), with the interaction layer replaced by the remote's D-pad:
 *  - OK: open the panel / confirm inside it; holding it on a channel row = favourite, holding
 *    it during catch-up (panel closed) = 2x speed
 *  - Menu/F2: open the panel with the schedule focused
 *  - Up/Down (panel closed): previous/next channel; Left/Right (catch-up): seek -/+10s
 *  - Digit keys: zap by channel number (after a 1.2s timeout, or at once on OK)
 *  - BACK: close the panel > back to live > confirm exit
 */
@Composable
fun TvPlayerScreen(vm: AppViewModel, onLogout: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current

    // Full-screen immersive + keep-awake while playing (a TV has no notch, so there is no cutout handling as on the phone)
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.hide(WindowInsetsCompat.Type.systemBars())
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

    var showSettings by remember { mutableStateOf(false) }
    val showClock = vm.settings.value.showClock
    val showBattery = vm.settings.value.showBattery

    val url by vm.playUrl
    val channel by vm.currentChannel
    val epg by vm.epg.collectAsState()
    val channels by vm.channels.collectAsState()
    val isLive by vm.isLive

    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var panelOpen by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var catchupProgress by remember { mutableStateOf(0f) }
    var speedActive by remember { mutableStateOf(false) }
    var autoRetries by remember { mutableStateOf(0) } // stream-recovery attempts (reset on READY)
    var epgFocusThisOpen by remember { mutableStateOf(false) } // this panel session was opened by Menu with the schedule focused
    var leftEdgeFocused by remember { mutableStateOf(false) } // focus is already in the channel panel's leftmost column (categories)
    var panelFocused by remember { mutableStateOf(true) } // focus is inside the panel (fallback: false when a row disappeared and focus was lost)
    var settingsFocusedNow by remember { mutableStateOf(false) } // focus is on the bottom-right settings button (excluded from the fallback check)
    var leftCloseArmed by remember { mutableStateOf(false) } // Left just closed the panel: swallow that same key's KeyUp
    var rightEdgeFocused by remember { mutableStateOf(false) } // focus is already in the channel panel's rightmost column (days)
    var rightOpenArmed by remember { mutableStateOf(false) } // Right just jumped to settings: swallow that same key's KeyUp
    val rootFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() } // the bottom-right settings button: focus returns here after the settings panel collapses
    val scope = rememberCoroutineScope()

    // Direct channel selection: digits typed so far + timeout/confirm
    var numInput by remember { mutableStateOf("") }
    var numJob by remember { mutableStateOf<Job?>(null) }
    var okDownAt by remember { mutableStateOf(0L) }
    var okSpeedJob by remember { mutableStateOf<Job?>(null) }
    var okTimerActive by remember { mutableStateOf(false) }

    // The schedule is loaded by EpgContent alone: the panel is always composed, so that one effect
    // covers zapping, picking a channel and cold start. A second load here only duplicated requests.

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
                // Live stream recovery: the first 2 attempts reconnect at once; after that there is no
                // immediate reconnect (so an error -> reconnect -> error loop cannot hammer the server) and
                // the watchdog keeps reconnecting on its back-off schedule; it never gives up
                val u: String? = url
                if (u != null && autoRetries < 2) {
                    autoRetries++
                    playerError = null
                    p?.let { PlayerFactory.switchTo(it, u, isLive) }
                } else {
                    playerError = when (error.errorCode) {
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                            "网络连接失败（未在 IPTV 网络内无法播放直播）"
                        else -> "播放失败：${error.errorCodeName}"
                    }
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
    // the wait (12s -> 30s -> 60s at most), reset on READY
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
    LaunchedEffect(url) { speedActive = false }

    // The controls hide by themselves after 4 seconds
    LaunchedEffect(controlsVisible, playerError, buffering, panelOpen) {
        if (controlsVisible && playerError == null && !buffering && !panelOpen) {
            delay(4000)
            controlsVisible = false
        }
    }

    // After the panel collapses, pull focus back to the root node (a row inside the panel holds it; without this Menu/OK stop working)
    LaunchedEffect(panelOpen) { if (!panelOpen) rootFocus.requestFocus() }

    // After the settings panel collapses, focus returns to the bottom-right settings button (a row
    // inside the panel holds it; without this OK would misfire on a row that has already slid out).
    // The channel panel slides back into place at the same time: Left returns to the day column and
    // OK reopens settings, closing the loop
    LaunchedEffect(showSettings) {
        if (!showSettings && panelOpen) {
            delay(250)
            runCatching { settingsFocus.requestFocus() }
        }
    }

    fun tryNumChannel(confirm: Boolean) {
        val input = numInput
        numJob?.cancel()
        numJob = null
        if (input.isEmpty()) return
        if (confirm || input.length >= 3) {
            val target = vm.channels.value.firstOrNull { it.num == input }
            if (target != null) {
                vm.play(target)
            } else if (confirm) {
                android.widget.Toast.makeText(context, "没有频道 $input", android.widget.Toast.LENGTH_SHORT).show()
            }
            numInput = ""
        } else {
            numJob = scope.launch {
                delay(1200)
                val t = vm.channels.value.firstOrNull { it.num == numInput }
                if (t != null) vm.play(t)
                numInput = ""
            }
        }
    }

    fun openPanel(focusEpg: Boolean) {
        panelOpen = true
        controlsVisible = true
        epgFocusThisOpen = focusEpg
    }

    // Hide the panel: the focus moves to the root first, while the rows are still focusable.
    // Otherwise Compose hops it across the rows as they lose focusability one by one, and every
    // hop overwrites the row the cursor really left (the panel re-opens on that row).
    fun closePanel(showControls: Boolean = false) {
        runCatching { rootFocus.requestFocus() }
        panelOpen = false
        controlsVisible = showControls
        epgFocusThisOpen = false
    }

    BackHandler {
        when {
            showSettings -> showSettings = false
            panelOpen -> closePanel()
            !isLive -> vm.backToLive()
            else -> showExitConfirm = true
        }
    }

    // Catch-up seek (Left/Right = -/+10s): the target position shows briefly in the centre
    var seekHint by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(seekHint) {
        if (seekHint != null) {
            delay(1200)
            seekHint = null
        }
    }

    fun seek(deltaMs: Long) {
        val p = player ?: return
        if (p.duration <= 0) return
        val target = (p.currentPosition + deltaMs).coerceIn(0, p.duration - 500)
        p.seekTo(target)
        seekHint = target
    }

    fun retry() {
        val u = url ?: return
        player?.let { PlayerFactory.switchTo(it, u, isLive) }
        playerError = null
    }

    // Key routing hangs on the outermost node: the panel container is a sibling subtree of the
    // video Box and preview only propagates along the ancestor chain, so hanging it on an inner Box
    // would miss the global keys (Menu, digits, ...) while focus is inside the panel.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { e ->
                    // Any key wakes the controls (keys inside dialogs/panels do not pass here)
                    if (e.type == KeyEventType.KeyUp) controlsVisible = true
                    val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter
                    when {
                        // ---- OK: panel closed = open it (held during catch-up = 2x speed); panel open = let through to the focused row ----
                        // The first KeyDown (not a repeat) starts a 350ms timer; repeats are only swallowed (same state machine as Panels.kt)
                        e.type == KeyEventType.KeyDown && isOk && !panelOpen && e.nativeKeyEvent.repeatCount == 0 -> {
                            okTimerActive = true
                            okSpeedJob?.cancel()
                            okSpeedJob = scope.launch {
                                delay(350) // below the system's 400ms long-press threshold
                                okTimerActive = false
                                if (!vm.isLive.value) {
                                    player?.setPlaybackSpeed(2f)
                                    speedActive = true
                                }
                            }
                            true
                        }
                        e.type == KeyEventType.KeyDown && isOk && !panelOpen -> true // auto-repeat
                        e.type == KeyEventType.KeyUp && isOk && !panelOpen -> {
                            okTimerActive = false
                            okSpeedJob?.cancel()
                            if (speedActive) {
                                player?.setPlaybackSpeed(1f)
                                speedActive = false
                            } else if (numInput.isNotEmpty()) {
                                tryNumChannel(confirm = true)
                            } else {
                                openPanel(focusEpg = false)
                            }
                            true
                        }
                        // ---- Esc/Backspace = Back (on the emulator, a physical keyboard's Esc is intercepted by the
                        // QEMU front end and KEYCODE_ESCAPE does not trigger the system BACK; Backspace sits right next
                        // to Esc and reaches it. Real remotes have neither key, so there are no side effects) ----
                        e.type == KeyEventType.KeyUp && (e.key == Key.Escape || e.key == Key.Backspace) -> {
                            when {
                                showSettings -> showSettings = false
                                panelOpen -> closePanel()
                                !isLive -> vm.backToLive()
                                else -> showExitConfirm = true
                            }
                            true
                        }
                        // ---- Menu/F2: settings panel open = close settings; panel open = close the panel; otherwise open the panel with the schedule focused ----
                        e.type == KeyEventType.KeyUp && (e.key == Key.Menu || e.key == Key.F2 || e.key == Key.PageUp) -> {
                            when {
                                showSettings -> showSettings = false
                                panelOpen -> closePanel()
                                else -> openPanel(focusEpg = true)
                            }
                            true
                        }
                        // ---- Up/Down: panel closed = zap; panel open = let navigation through ----
                        e.type == KeyEventType.KeyUp && !panelOpen &&
                            (e.key == Key.DirectionUp || e.key == Key.DirectionDown) -> {
                            if (numInput.isEmpty()) vm.playNeighbor(if (e.key == Key.DirectionDown) 1 else -1)
                            true
                        }
                        // ---- Right: panel closed = open the panel (same as OK; not while a channel number is being typed) ----
                        e.type == KeyEventType.KeyUp && !panelOpen && numInput.isEmpty() &&
                            e.key == Key.DirectionRight -> {
                            openPanel(focusEpg = false)
                            true
                        }
                        // ---- Left, panel open: focus already in the leftmost column (categories) = close the panel ----
                        // This has to be intercepted on KeyDown: a direction key moves focus on KeyDown, so if the
                        // decision waited for KeyUp, focus would already have moved into the category column in this
                        // frame and one key press would turn into "move + close"
                        e.type == KeyEventType.KeyDown && panelOpen && leftEdgeFocused &&
                            e.key == Key.DirectionLeft -> {
                            closePanel()
                            leftCloseArmed = true
                            true
                        }
                        // KeyUp of that same key: the panel was just closed by Left, swallow it (otherwise it would misfire a -10s seek during catch-up)
                        e.type == KeyEventType.KeyUp && leftCloseArmed &&
                            e.key == Key.DirectionLeft -> {
                            leftCloseArmed = false
                            true
                        }
                        // ---- Direction keys, panel open, fallback: focus neither inside the panel (focus lost because
                        // the list was empty when the panel opened, the focused row disappeared, ...) nor on the
                        // settings button = focus is lost; any direction key closes the panel to recover (reopening
                        // restores it) ----
                        e.type == KeyEventType.KeyDown && panelOpen && !showSettings &&
                            !panelFocused && !settingsFocusedNow && (
                            e.key == Key.DirectionLeft || e.key == Key.DirectionUp ||
                                e.key == Key.DirectionDown) -> {
                            closePanel()
                            if (e.key == Key.DirectionLeft) leftCloseArmed = true // swallow that key's KeyUp so catch-up does not seek by mistake
                            true
                        }
                        // ---- Right, panel open: focus already in the rightmost column (days) = focus jumps to the settings button ----
                        // (it does not open settings directly: focus goes to the button and OK goes in from there; the
                        // decision has to be made on KeyDown to avoid falling through; the official focusProperties exit
                        // does not work in this Compose version, see the comments in Panels.kt)
                        e.type == KeyEventType.KeyDown && panelOpen && !showSettings &&
                            rightEdgeFocused && e.key == Key.DirectionRight -> {
                            runCatching { settingsFocus.requestFocus() }
                            rightOpenArmed = true
                            true
                        }
                        // KeyUp of that same key: swallow it (so it cannot misfire a tap on the day row, etc.)
                        e.type == KeyEventType.KeyUp && rightOpenArmed &&
                            e.key == Key.DirectionRight -> {
                            rightOpenArmed = false
                            true
                        }
                        // ---- Left: seek back during catch-up (seeking forward is left to holding OK for 2x speed; Right has given way to opening the panel) ----
                        e.type == KeyEventType.KeyUp && !panelOpen && !isLive &&
                            e.key == Key.DirectionLeft -> {
                            seek(-10_000)
                            true
                        }
                        // ---- Digit keys: direct channel selection (while the panel is closed) ----
                        e.type == KeyEventType.KeyUp && !panelOpen && digitKeys.containsKey(e.key) -> {
                            if (numInput.length < 3) {
                                numInput += digitKeys.getValue(e.key)
                                tryNumChannel(confirm = false)
                            }
                            true
                        }
                        else -> false
                    }
                },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(rootFocus)
                .focusable(),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                },
                update = { v ->
                    val u = url ?: return@AndroidView
                    val existing = player
                    when {
                        existing == null -> {
                            val p = PlayerFactory.create(v.context, u, isLive)
                            player = p
                            v.player = p
                        }
                        existing.currentMediaItem?.localConfiguration?.uri?.toString() != u -> {
                            PlayerFactory.switchTo(existing, u, isLive)
                            buffering = true
                        }
                    }
                },
            )

            // Buffering: channel name + spinner, so the screen is not plain black
            // Hidden while the settings panel is open: on the 960dp-wide canvas the panel's left
            // edge would cover this centred indicator (same rule as the bottom control bar)
            if (buffering && playerError == null && url != null && !showSettings) {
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

            // Central time indicator for catch-up seeks (shows for 1.2s after Left/Right = -/+10s)
            if (seekHint != null && !isLive) {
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
                            formatPlaybackMs(seekHint ?: 0),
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

            // Hold-for-2x indicator
            if (speedActive) {
                Surface(
                    color = Color(0xB3000000),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Icon(Icons.Filled.FastForward, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("2倍速中", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Direct channel selection indicator
            if (numInput.isNotEmpty()) {
                Surface(
                    color = Color(0xB3000000),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 10.dp),
                ) {
                    Text(
                        "频道 $numInput",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                    )
                }
            }

            // Error state
            // Hidden while the settings panel is open: the panel would cover the right half of this
            // centred card, including its buttons
            if (playerError != null && !showSettings) {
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
                        Text("直播需要在 IPTV 专网内；回看节目可正常播放", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f))
                        Spacer(Modifier.height(12.dp))
                        Row {
                            Button(onClick = { retry() }) {
                                Icon(Icons.Filled.Refresh, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("重试")
                            }
                            Spacer(Modifier.width(12.dp))
                            Surface(onClick = { openPanel(focusEpg = true) }, shape = RoundedCornerShape(20.dp)) {
                                Text("看回看", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }

            // ---- Top overlay (hidden while a panel is open: the panel already shows the information) ----
            FadeOverlay(
                visible = controlsVisible && !panelOpen,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.width(8.dp))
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
                        val now = channel?.let { vm.nowMap.value[it.uuid]?.name }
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

            // Top right, always there: monochrome battery (optional) + 24h clock (optional)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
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

            // Bottom right: Settings (shown while the channel panel is open and the settings panel is not; Right on the day column jumps here: tvExitRight)
            FadeOverlay(
                visible = panelOpen && !showSettings,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp),
            ) {
                Surface(
                    onClick = { showSettings = true },
                    // Focus highlight: when Right jumps here the user can see where the focus is
                    color = if (settingsFocusedNow) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else Color(0x66000000),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .focusRequester(settingsFocus)
                        .onFocusChanged { settingsFocusedNow = it.isFocused },
                ) {
                    Icon(Icons.Filled.Settings, "设置", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
                }
            }

            // ---- Bottom overlay: catch-up progress + back to live (full width along the bottom; hidden while the settings panel is open) ----
            FadeOverlay(
                visible = controlsVisible && !showSettings,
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
                            // The same seek bar as on the phone (a TV has no touch, so the drag/tap callbacks are left empty; seeking goes through Left/Right)
                            Scrubber(
                                fraction = catchupProgress,
                                onScrub = {},
                                onScrubEnd = {},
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
                    }
                }
            }
        }

        // ---- Left: channel panel (the shared ChannelPanel, always composed, slides in and out) ----
        // While the settings panel is open the channel panel slides out of the way and slides back
        // into place when it closes (the panelOpen state is kept).
        // On catch-up the bottom control bar carries progress / back to live: the panel lifts its
        // bottom to leave the full width (same 220ms timing)
        val slideOut by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (panelOpen && !showSettings) 0f else 1f,
            animationSpec = androidx.compose.animation.core.tween(220),
            label = "panelSlide",
        )
        val panelLift by androidx.compose.animation.core.animateDpAsState(
            targetValue = if (panelOpen && !isLive) 76.dp else 0.dp, // height of the bottom control bar
            animationSpec = androidx.compose.animation.core.tween(220),
            label = "panelLift",
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .padding(start = 44.dp)
                .padding(bottom = panelLift)
                .graphicsLayer {
                    translationX = -(size.width + 100f) * slideOut
                    alpha = 1f - slideOut
                },
        ) {
            ChannelPanel(
                vm = vm,
                channels = channels,
                panelOpen = panelOpen,
                epgPrograms = epg?.programs ?: emptyList(),
                onPlayChannel = { /* the panel stays open for further zapping (same as the phone) */ },
                onPlayCatchup = { vm.playCatchup(it); closePanel(showControls = true) },
                tvMode = true,
                tvFocusEpg = epgFocusThisOpen,
                tvInteractive = panelOpen && !showSettings,
                tvLeftEdgeFocused = { leftEdgeFocused = it },
                tvPanelFocused = { panelFocused = it },
                tvRightEdgeFocused = { rightEdgeFocused = it },
            )
        }

        // ---- Right: settings panel (the shared SettingsPanel with tvMode; a TV has no touch scrim, Back/Menu collapse it) ----
        SettingsPanel(
            vm = vm,
            open = showSettings,
            tvMode = true,
            onClose = { showSettings = false },
            onLogout = onLogout,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

/** Remote digit key -> character mapping (also used by TvLoginScreen). */
internal val digitKeys = mapOf(
    Key.Zero to '0', Key.One to '1', Key.Two to '2', Key.Three to '3', Key.Four to '4',
    Key.Five to '5', Key.Six to '6', Key.Seven to '7', Key.Eight to '8', Key.Nine to '9',
)

