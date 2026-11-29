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
 * TV 全屏播放页：与手机端 PlayerScreen 同一套 UI（共享 ChannelPanel/EpgContent），
 * 交互层换成遥控器 D-pad：
 *  - OK：开面板 / 面板内确认；频道行长按=收藏，回看中(面板关)长按=2 倍速
 *  - 菜单/F2：开面板并聚焦节目单
 *  - 上/下(面板关)：上一个/下一个频道；左/右(回看)：seek ∓10s
 *  - 数字键：频道号换台（1.2s 超时或 OK 立即）
 *  - BACK：收面板 > 回直播 > 退出确认
 */
@Composable
fun TvPlayerScreen(vm: AppViewModel, onLogout: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current

    // 全屏沉浸 + 播放期间常亮（TV 无刘海，比手机端少 cutout 处理）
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

    // 退出确认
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
    var autoRetries by remember { mutableStateOf(0) } // 断流自愈次数（READY 后清零）
    var epgFocusThisOpen by remember { mutableStateOf(false) } // 菜单键开的本次面板会话聚焦节目单
    var leftEdgeFocused by remember { mutableStateOf(false) } // 焦点已在频道面板最左列（分类列）
    var panelFocused by remember { mutableStateOf(true) } // 焦点在面板内（兜底：行消失致丢焦时为 false）
    var settingsFocusedNow by remember { mutableStateOf(false) } // 焦点在右下角设置按钮（兜底判定的排除项）
    var leftCloseArmed by remember { mutableStateOf(false) } // 左键刚关掉面板：吞同一按键的 KeyUp
    var rightEdgeFocused by remember { mutableStateOf(false) } // 焦点已在频道面板最右列（日期列）
    var rightOpenArmed by remember { mutableStateOf(false) } // 右键刚跳设置：吞同一按键的 KeyUp
    val rootFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() } // 右下角设置按钮：设置面板收起后焦点收回
    val scope = rememberCoroutineScope()

    // 频道号直选：已输数字 + 超时/确认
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

    // 播放器状态监听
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
                // 直播流断开自愈：前 2 次立即快速重连；此后不再立即重连（防
                // error→重连→error 循环打爆），由看门狗按退避节奏继续自动重连，永不躺平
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

    // 播放停滞看门狗：静默断流有两种形态——①BUFFERING 停滞（缓冲圈无限转、服务端已无
    // 会话）②READY/IDLE 停滞（画面定格，连 onPlayerError 都不抛）。对 playWhenReady 的流
    // 监测：播放中须 position 与 buffered 双冻结、缓冲中 buffered 冻结才判死——解码慢
    // （position 停但数据仍在收）不误杀；暂停不监测。
    // 重连永不放弃但指数退避：连续失败越多重连间隔越长（12s→30s→60s 封顶），READY 清零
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

    // 回看进度条 + 时间标签（已播/总时长）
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
                if (p.duration > 0) { // 上游缺 ENDLIST 时 duration 不解析（服务端已补 ENDLIST 修复），位置时间照走
                    catchupProgress = (p.currentPosition.toFloat() / p.duration).coerceIn(0f, 1f)
                    catchupDurMs = p.duration
                }
            }
            delay(1000)
        }
    }

    // 切换节目/频道时复位倍速状态
    LaunchedEffect(url) { speedActive = false }

    // 控制层 4 秒自动隐藏
    LaunchedEffect(controlsVisible, playerError, buffering, panelOpen) {
        if (controlsVisible && playerError == null && !buffering && !panelOpen) {
            delay(4000)
            controlsVisible = false
        }
    }

    // 面板收起后把焦点收回根节点（面板里的行会持有焦点，不收回则菜单/OK 失灵）
    LaunchedEffect(panelOpen) { if (!panelOpen) rootFocus.requestFocus() }

    // 设置面板收起后焦点收回右下角设置按钮（面板内行持有焦点，不收回则 OK 会误触已滑出的行；
    // 频道面板此时滑回原位，Left 回日期列、OK 重开设置，形成闭环）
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

    // 回看 seek（左右键 ±10s）：目标位置中央短显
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

    // 按键路由挂最外层：面板容器是视频 Box 的兄弟子树，preview 只沿祖先链传播，
    // 挂内层 Box 会漏掉"焦点在面板内"时的菜单/数字等全局键。
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { e ->
                    // 任意键唤醒控制层（对话框/面板内按键不经过这里）
                    if (e.type == KeyEventType.KeyUp) controlsVisible = true
                    val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter
                    when {
                        // ---- OK：面板关=开面板（长按且回看中=2 倍速）；面板开=放行给聚焦行 ----
                        // 首个 KeyDown（非 repeat）启动 350ms 计时；repeat 只吞（同 Panels.kt 状态机）
                        e.type == KeyEventType.KeyDown && isOk && !panelOpen && e.nativeKeyEvent.repeatCount == 0 -> {
                            okTimerActive = true
                            okSpeedJob?.cancel()
                            okSpeedJob = scope.launch {
                                delay(350) // 低于系统 400ms 长按阈值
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
                        // ---- Esc/Backspace = 返回（模拟器物理键盘的 Esc 在 QEMU 前端
                        // 就被保留拦截、且 KEYCODE_ESCAPE 不触发系统 BACK；Backspace 紧邻
                        // Esc 可直达。真机遥控器无此二键，无副作用）----
                        e.type == KeyEventType.KeyUp && (e.key == Key.Escape || e.key == Key.Backspace) -> {
                            when {
                                showSettings -> showSettings = false
                                panelOpen -> closePanel()
                                !isLive -> vm.backToLive()
                                else -> showExitConfirm = true
                            }
                            true
                        }
                        // ---- 菜单/F2：设置面板开=收设置；面板开=收面板；否则开面板并聚焦节目单 ----
                        e.type == KeyEventType.KeyUp && (e.key == Key.Menu || e.key == Key.F2 || e.key == Key.PageUp) -> {
                            when {
                                showSettings -> showSettings = false
                                panelOpen -> closePanel()
                                else -> openPanel(focusEpg = true)
                            }
                            true
                        }
                        // ---- 上/下：面板关=换台；面板开=放行导航 ----
                        e.type == KeyEventType.KeyUp && !panelOpen &&
                            (e.key == Key.DirectionUp || e.key == Key.DirectionDown) -> {
                            if (numInput.isEmpty()) vm.playNeighbor(if (e.key == Key.DirectionDown) 1 else -1)
                            true
                        }
                        // ---- 右键：面板关=开面板（与 OK 同义；频道号输入中不抢）----
                        e.type == KeyEventType.KeyUp && !panelOpen && numInput.isEmpty() &&
                            e.key == Key.DirectionRight -> {
                            openPanel(focusEpg = false)
                            true
                        }
                        // ---- 左键·面板开：焦点已在最左列（分类列）=收面板 ----
                        // 必须在 KeyDown 拦截：方向键的焦点移动发生在 KeyDown，
                        // 若等 KeyUp 判定，焦点已在本帧移入分类列，一次按键会变成"移动+关闭"
                        e.type == KeyEventType.KeyDown && panelOpen && leftEdgeFocused &&
                            e.key == Key.DirectionLeft -> {
                            closePanel()
                            leftCloseArmed = true
                            true
                        }
                        // 同一按键的 KeyUp：面板刚被左键关掉，吞掉（否则回看中会误触 seek -10s）
                        e.type == KeyEventType.KeyUp && leftCloseArmed &&
                            e.key == Key.DirectionLeft -> {
                            leftCloseArmed = false
                            true
                        }
                        // ---- 方向键·面板开·兜底：焦点不在面板内（开面板时列表空、焦点行消失等
                        // 丢焦场景）且不在设置按钮上=焦点已丢，任意方向键收面板救回（重开即恢复）----
                        e.type == KeyEventType.KeyDown && panelOpen && !showSettings &&
                            !panelFocused && !settingsFocusedNow && (
                            e.key == Key.DirectionLeft || e.key == Key.DirectionUp ||
                                e.key == Key.DirectionDown) -> {
                            closePanel()
                            if (e.key == Key.DirectionLeft) leftCloseArmed = true // 吞同键 KeyUp 防回看误 seek
                            true
                        }
                        // ---- 右键·面板开：焦点已在最右列（日期列）=焦点跳到设置按钮 ----
                        // （不直接打开——焦点到按钮，OK 再进；必须 KeyDown 判定防穿透；
                        //  官方 focusProperties 出口在此 Compose 版本不生效，见 Panels.kt 注释）
                        e.type == KeyEventType.KeyDown && panelOpen && !showSettings &&
                            rightEdgeFocused && e.key == Key.DirectionRight -> {
                            runCatching { settingsFocus.requestFocus() }
                            rightOpenArmed = true
                            true
                        }
                        // 同一按键的 KeyUp：吞掉（防误触日期行点击等）
                        e.type == KeyEventType.KeyUp && rightOpenArmed &&
                            e.key == Key.DirectionRight -> {
                            rightOpenArmed = false
                            true
                        }
                        // ---- 左键：回看退后 seek（前进交给长按 OK 2 倍速；右键已让位开面板）----
                        e.type == KeyEventType.KeyUp && !panelOpen && !isLive &&
                            e.key == Key.DirectionLeft -> {
                            seek(-10_000)
                            true
                        }
                        // ---- 数字键：频道号直选（面板关时）----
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

            // 缓冲中：频道名 + 加载动画，避免纯黑屏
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

            // 回看 seek 中央时间指示（左右键 ±10s 后短显 1.2s）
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

            // 长按 2 倍速指示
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

            // 频道号直选指示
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

            // 错误态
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

            // ---- 顶部叠加层（面板打开时隐藏：信息已在面板内）----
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

            // 右上角常驻：单色电量（可关）+ 24h 时钟（可关）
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

            // 右下角：设置（频道面板开且设置面板未开时显示；日期列按右键直达——tvExitRight）
            FadeOverlay(
                visible = panelOpen && !showSettings,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp),
            ) {
                Surface(
                    onClick = { showSettings = true },
                    // 焦点高亮：右键跳过来时用户能看见焦点在哪
                    color = if (settingsFocusedNow) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else Color(0x66000000),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .focusRequester(settingsFocus)
                        .onFocusChanged { settingsFocusedNow = it.isFocused },
                ) {
                    Icon(Icons.Filled.Settings, "设置", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
                }
            }

            // ---- 底部叠加层：回看进度 + 回到直播（全宽贴底；设置面板打开时隐藏）----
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
                            // 与手机端同款进度条（TV 无触摸，拖动/点按回调空置；seek 走左右键）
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

        // ---- 左侧：频道面板（共享 ChannelPanel，常驻组合滑出动画）----
        // 设置面板打开时频道面板暂避滑出，关闭后滑回原位（panelOpen 状态保留）。
        // 回看时底部控制条有进度/回到直播：面板底部抬升让出全宽（同 220ms 节奏）
        val slideOut by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (panelOpen && !showSettings) 0f else 1f,
            animationSpec = androidx.compose.animation.core.tween(220),
            label = "panelSlide",
        )
        val panelLift by androidx.compose.animation.core.animateDpAsState(
            targetValue = if (panelOpen && !isLive) 76.dp else 0.dp, // 底部控制条高度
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
                onPlayChannel = { /* 保持面板打开便于连续换台（与手机端一致） */ },
                onPlayCatchup = { vm.playCatchup(it); closePanel(showControls = true) },
                tvMode = true,
                tvFocusEpg = epgFocusThisOpen,
                tvInteractive = panelOpen && !showSettings,
                tvLeftEdgeFocused = { leftEdgeFocused = it },
                tvPanelFocused = { panelFocused = it },
                tvRightEdgeFocused = { rightEdgeFocused = it },
            )
        }

        // ---- 右侧：设置面板（共享 SettingsPanel，tvMode；TV 无触摸遮罩，Back/菜单键收起）----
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

/** 遥控器数字键 → 字符映射（TvLoginScreen 复用）。 */
internal val digitKeys = mapOf(
    Key.Zero to '0', Key.One to '1', Key.Two to '2', Key.Three to '3', Key.Four to '4',
    Key.Five to '5', Key.Six to '6', Key.Seven to '7', Key.Eight to '8', Key.Nine to '9',
)

