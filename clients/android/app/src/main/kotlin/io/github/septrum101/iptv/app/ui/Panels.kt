package io.github.septrum101.iptv.app.ui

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
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.septrum101.iptv.app.AppViewModel
import io.github.septrum101.iptv.core.Channel
import io.github.septrum101.iptv.core.Program
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 手机/TV 共享的频道面板与节目单（视觉 1:1 单源维护）。
 *
 * `tvMode=false`（手机）：触摸交互——combinedClickable 单击/长按、clickable。
 * `tvMode=true`（TV）：D-pad 交互——行可聚焦，焦点 tint 高亮；OK 短按=单击、
 * 长按 400ms=长按（对齐手机长按语义），由行自身的 onPreviewKeyEvent 处理。
 */

/** 独立作用域的淡入淡出容器（规避嵌套 RowScope 的 AnimatedVisibility 歧义）。 */
@Composable
fun FadeOverlay(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(),
        exit = fadeOut(),
    ) { content() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChannelPanel(
    vm: AppViewModel,
    channels: List<Channel>,
    panelOpen: Boolean,
    epgPrograms: List<Program>,
    onPlayChannel: () -> Unit,
    onPlayCatchup: (String) -> Unit,
    tvMode: Boolean = false,
    /** TV：本次面板会话是否聚焦节目单（菜单键开=真，OK 开=假；随面板关闭复位） */
    tvFocusEpg: Boolean = false,
    /** TV：分类列尾部显示"设置"项（方向键到不了屏幕角落的悬浮按钮） */
    onOpenSettings: (() -> Unit)? = null,
) {
    val current by vm.currentChannel
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val channelListState = rememberLazyListState()
    val curRowFocus = remember { FocusRequester() } // TV：OK 开面板聚焦当前频道行

    // TV：面板打开边沿聚焦（全屏根节点做方向搜索无候选，必须显式落焦；
    // 菜单键路径的节目单聚焦由 EpgContent 的 tvFocusEpg 处理）
    LaunchedEffect(panelOpen) {
        if (tvMode && panelOpen && !tvFocusEpg) {
            kotlinx.coroutines.delay(300) // 等滑出动画 + 频道列表定位
            runCatching { curRowFocus.requestFocus() }
        }
    }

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
                    var focused by remember { mutableStateOf(false) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                when {
                                    active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                    tvMode && focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    else -> Color.Transparent
                                }
                            )
                            .onFocusChanged { focused = it.isFocused }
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
                // TV：分类列尾部的"设置"项（方向键到不了屏幕角落的悬浮设置按钮）
                if (tvMode && onOpenSettings != null) {
                    item(key = "tv-settings") {
                        var settingsFocused by remember { mutableStateOf(false) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (settingsFocused) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.Transparent)
                                .onFocusChanged { settingsFocused = it.isFocused }
                                .clickable { onOpenSettings() }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                "设置",
                                color = if (settingsFocused) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.75f),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                            )
                        }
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
                            if (tvMode) "在频道行长按 OK 添加收藏" else "长按频道添加收藏",
                            color = Color.White.copy(alpha = 0.4f),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
                items(sorted, key = { it.uuid }) { ch ->
                    val isCur = current?.uuid == ch.uuid
                    var focused by remember { mutableStateOf(false) }
                    val rowScope = rememberCoroutineScope()
                    var longFired by remember { mutableStateOf(false) }
                    var timerActive by remember { mutableStateOf(false) }
                    fun shortPress() {
                        vm.play(ch)
                        onPlayChannel()
                    }
                    fun longPress() {
                        vm.toggleFavorite(ch)
                        android.widget.Toast.makeText(
                            ctx,
                            if (ch.favorite) "已取消收藏 · ${ch.name}" else "已收藏 · ${ch.name}",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                when {
                                    tvMode && focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                                    isCur -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                    else -> Color.Transparent
                                }
                            )
                            .onFocusChanged { focused = it.isFocused }
                            .then(
                                if (tvMode) {
                                    // OK 短按=换台；按住 400ms=收藏（定时器触发，与手机端 onPress 同构，
                                    // 不依赖 KeyUp 到达时序）
                                    (if (isCur) Modifier.focusRequester(curRowFocus) else Modifier)
                                        .focusable()
                                        .onPreviewKeyEvent { e ->
                                            val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter
                                            when {
                                                // 长按状态机（与真遥控器/键盘 auto-repeat 兼容）：
                                                //  - 首个 KeyDown（repeatCount==0）开启 350ms 计时并标记手势未完结
                                                //  - repeat KeyDown 只吞掉，不重置计时
                                                //  - KeyUp 在 350ms 内=短按（换台），之后=长按已由计时器触发
                                                e.type == KeyEventType.KeyDown && isOk && e.nativeKeyEvent.repeatCount == 0 -> {
                                                    longFired = false
                                                    timerActive = true
                                                    rowScope.launch {
                                                        kotlinx.coroutines.delay(350)
                                                        timerActive = false
                                                        if (!longFired) { longFired = true; longPress() }
                                                    }
                                                    true
                                                }
                                                e.type == KeyEventType.KeyDown && isOk -> true // auto-repeat
                                                e.type == KeyEventType.KeyUp && isOk -> {
                                                    timerActive = false
                                                    if (!longFired) { longFired = true; shortPress() }
                                                    true
                                                }
                                                else -> false
                                            }
                                        }
                                } else {
                                    Modifier.combinedClickable(onClick = ::shortPress, onLongClick = ::longPress)
                                }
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
                tvMode = tvMode,
                tvFocusEpg = tvFocusEpg,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun EpgContent(
    vm: AppViewModel,
    epgPrograms: List<Program>,
    panelOpen: Boolean,
    onPlayCatchup: (String) -> Unit,
    modifier: Modifier = Modifier,
    tvMode: Boolean = false,
    tvFocusEpg: Boolean = false,
) {
    val current by vm.currentChannel
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val playingRowFocus = remember { FocusRequester() } // TV：菜单键聚焦正在播的节目行

    // TV：菜单键进入 → 等列表定位到正在播后聚焦该行（行是懒组合，重试至可聚焦）
    LaunchedEffect(panelOpen, tvFocusEpg) {
        if (tvMode && panelOpen && tvFocusEpg) {
            repeat(10) {
                if (runCatching { playingRowFocus.requestFocus() }.isSuccess) return@LaunchedEffect
                kotlinx.coroutines.delay(250)
            }
        }
    }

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
                    LazyColumn(
                        state = progListState,
                        modifier = Modifier.weight(1f),
                    ) {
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
                            var focused by remember { mutableStateOf(false) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        when {
                                            tvMode && focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                                            playing -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                            else -> Color.Transparent
                                        }
                                    )
                                    .onFocusChanged { focused = it.isFocused }
                                    .then(
                                        if (tvMode) {
                                            (if (playing) Modifier.focusRequester(playingRowFocus) else Modifier)
                                                .focusable()
                                                .onPreviewKeyEvent { e ->
                                                    val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter
                                                    when {
                                                        // 吞掉 KeyDown 防误触发，KeyUp 短按播放回看
                                                        e.type == KeyEventType.KeyDown && isOk -> true
                                                        e.type == KeyEventType.KeyUp && isOk -> {
                                                            catchup?.let(onPlayCatchup); true
                                                        }
                                                        else -> false
                                                    }
                                                }
                                        } else {
                                            Modifier.clickable(enabled = catchup != null) { catchup?.let(onPlayCatchup) }
                                        }
                                    )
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
                    var focused by remember { mutableStateOf(false) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                when {
                                    active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                    tvMode && focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    else -> Color.Transparent
                                }
                            )
                            .onFocusChanged { focused = it.isFocused }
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
