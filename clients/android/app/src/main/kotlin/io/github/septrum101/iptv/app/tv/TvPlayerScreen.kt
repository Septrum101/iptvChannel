package io.github.septrum101.iptv.app.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import io.github.septrum101.iptv.app.AppViewModel
import io.github.septrum101.iptv.core.PlayerFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Full-screen player with a D-pad driven EPG side panel. */
@Composable
fun TvPlayerScreen(vm: AppViewModel, onExit: () -> Unit) {
    val url by vm.playUrl
    val channel by vm.currentChannel
    val epg by vm.epg.collectAsState()
    val error by vm.error.collectAsState()
    var showEpg by remember { mutableStateOf(false) }
    var epgDate by remember(channel?.uuid) { mutableStateOf<String?>(null) } // null = 今天，换台重置
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    val rootFocus = remember { FocusRequester() }

    LaunchedEffect(channel?.uuid) { channel?.let { vm.loadEpg(it.uuid) } }
    // 节目单轮询：面板开着时 30s 刷新当前日期（分钟级补回看标记）
    LaunchedEffect(showEpg, channel?.uuid, epgDate) {
        while (showEpg) {
            kotlinx.coroutines.delay(30_000)
            channel?.let { vm.loadEpg(it.uuid, epgDate) }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player?.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { player?.play() }
    DisposableEffect(Unit) {
        onDispose {
            player?.release()
            player = null
        }
    }

    // 按键（onPreviewKeyEvent 挂根节点：无论焦点落在哪个子组件，遥控器按键都先到这里）
    //  - 菜单：回看中→回直播；直播中→开/关节目单
    //  - 上/下：节目单没开时打开；开着时放行给面板内导航（日期条/节目行）
    //  - 返回：先收节目单，再退回浏览页
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyUp) return@onPreviewKeyEvent false
                when (e.key) {
                    // 真机遥控器是 Menu 键；模拟器键盘没有 MENU 映射，F2/PageUp 等价
                    Key.Menu, Key.F2, Key.PageUp -> {
                        if (!vm.isLive.value) vm.backToLive() else showEpg = !showEpg
                        true
                    }
                    Key.DirectionUp, Key.DirectionDown -> {
                        if (!showEpg) { showEpg = true; true } else false
                    }
                    Key.Back -> {
                        if (showEpg) { showEpg = false; true } else { onExit(); true }
                    }
                    else -> false
                }
            },
    ) {
        // 节目单收起后把焦点收回根节点：PlayerView 控制条已禁用，但面板里的
        // 日期条/节目行会持有焦点，不收回的话后续菜单/返回键走不到根节点。
        LaunchedEffect(showEpg) { if (!showEpg) rootFocus.requestFocus() }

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
                    if (vm.isLive.value) "菜单键：节目单" else "上/下键：节目单",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.6f),
                )
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }

            Row(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    factory = { ctx -> PlayerView(ctx).apply { useController = false } },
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
                    TvEpgPanel(
                        vm = vm,
                        channelName = channel?.name ?: "",
                        epgDate = epgDate,
                        onDateChange = { epgDate = it },
                    )
                }
            }
        }
    }
}

@Composable
private fun TvEpgPanel(
    vm: AppViewModel,
    channelName: String,
    epgDate: String?,
    onDateChange: (String?) -> Unit,
) {
    val epg by vm.epg.collectAsState()
    val listState = rememberLazyListState()

    // 定位到正在播放的节目（今天）：面板打开/换台时触发一次，轮询与浏览不重定位
    LaunchedEffect(channelName, epgDate) {
        if (epgDate == null) {
            val uuid = vm.currentChannel.value?.uuid
            val ready = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                while (!(vm.epgChannel.value == uuid && !vm.epg.value?.programs.isNullOrEmpty())) {
                    kotlinx.coroutines.delay(100)
                }
                true
            } == true
            kotlinx.coroutines.delay(50) // 等列表布局
            if (ready) {
                val programs = vm.epg.value?.programs ?: emptyList()
                val now = System.currentTimeMillis() / 1000
                var idx = programs.indexOfFirst { it.start <= now && now < it.end }
                if (idx < 0) idx = programs.indexOfFirst { it.start > now }
                if (idx >= 0) listState.scrollToItem(idx)
            }
        }
    }

    Column(
        modifier = Modifier
            .width(320.dp)
            .fillMaxHeight()
            .background(Color(0xE6101014))
            .padding(12.dp),
    ) {
        Text("节目单 · $channelName", style = MaterialTheme.typography.titleMedium, color = Color.White)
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
                        onDateChange(date)
                        vm.currentChannel.value?.let { vm.loadEpg(it.uuid, date) }
                    },
                    label = { Text(label) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        val programs = epg?.programs ?: emptyList()
        val nowSec = remember(programs) { System.currentTimeMillis() / 1000 }
        LazyColumn(state = listState) {
            items(programs, key = { "${it.start}-${it.name}" }) { p ->
                val playing = p.start <= nowSec && nowSec < p.end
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
                        Text(
                            p.name,
                            color = if (playing) MaterialTheme.colorScheme.primary else Color.White,
                            maxLines = 2,
                        )
                        if (playing) {
                            Text("正在播", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        } else if (p.catchupUrl != null) {
                            Text("可回看", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }
            }
        }
    }
}
