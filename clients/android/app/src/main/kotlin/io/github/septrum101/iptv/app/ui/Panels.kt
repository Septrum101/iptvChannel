package io.github.septrum101.iptv.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.septrum101.iptv.app.AppViewModel
import io.github.septrum101.iptv.core.Channel
import io.github.septrum101.iptv.core.Program
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * Channel panel and EPG shared by the phone and the TV builds (one visual source).
 *
 * `tvMode=false` (phone): touch — combinedClickable tap/long-press, clickable.
 * `tvMode=true` (TV): D-pad — rows are focusable. Three row states each own one visual cue so
 * they never read alike: the D-pad cursor is a 2dp primary outline with a faint fill, the
 * channel/program on air is a small equaliser in the row's left padding, and the category/day in
 * effect is primary-coloured text with a short static bar. OK short-press = tap, holding it for
 * 400ms = long-press (same meaning as on the phone), handled by the row's own onPreviewKeyEvent.
 */

/** How long the cursor must rest on a channel row before the programme column previews it. */
private const val EPG_PREVIEW_SETTLE_MS = 250L

/** Phase 0→1, looping. Only composed while the panel is on screen, so nothing animates off-stage. */
@Composable
private fun rememberEqualizerPhase(): State<Float> {
    val transition = rememberInfiniteTransition(label = "equalizer")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1100, easing = LinearEasing)),
        label = "equalizerPhase",
    )
}

/**
 * "On air" marker on both the phone and the TV: three equaliser bars in the row's left padding,
 * clear of both the focus outline (2dp, TV) and the text (listRowStartPadding in). [animated] is
 * false while the panel is off-stage. The phase is read inside the draw block, so the animation
 * only redraws and never recomposes the row.
 */
private fun Modifier.tvEqualizer(color: Color, animated: Boolean, phase: () -> Float): Modifier = drawBehind {
    val unit = 1.dp.toPx()
    val bar = 1.4f * unit
    val gap = 1f * unit
    val start = 3f * unit
    val amplitudes = floatArrayOf(0.8f, 1f, 0.9f)
    val idle = floatArrayOf(9f, 18f, 13f)
    val p = phase()
    for (i in 0 until 3) {
        val heightDp = if (animated) {
            13f + 7f * amplitudes[i] * sin((p + i / 3f) * 2f * PI.toFloat())
        } else idle[i]
        val h = heightDp * unit
        drawRoundRect(
            color,
            topLeft = Offset(start + i * (bar + gap), (size.height - h) / 2f),
            size = Size(bar, h),
            cornerRadius = CornerRadius(bar / 2f),
        )
    }
}

/** "In effect" marker for the category/day columns: a short static bar in the row's left padding. */
private fun Modifier.tvActiveMarker(color: Color): Modifier = drawBehind {
    val unit = 1.dp.toPx()
    val w = 4f * unit
    val h = 20f * unit
    drawRoundRect(
        color,
        topLeft = Offset(2f * unit, (size.height - h) / 2f),
        size = Size(w, h),
        cornerRadius = CornerRadius(2f * unit),
    )
}

/** Colour of the favourite star: a warm gold, as the palette's blue is the playing channel's. */
private val FavoriteGold = Color(0xFFF5C244)

/**
 * "Favourite" marker on both the phone and the TV: a small gold star at the right end of the
 * channel number's box, after the number (three digits still leave room for it). It is not in
 * the row's left padding, which is the playing channel's equaliser: a favourite that is on air
 * shows both, and the star never has to make way for anything. The name keeps its normal colour:
 * colouring it (it used to take the theme's tertiary) read as an alert, and the palette has no
 * third colour to spare; the star takes no width from the name either.
 */
@Composable
private fun Modifier.favoriteMarker(): Modifier {
    val painter = rememberVectorPainter(Icons.Filled.Star)
    return drawBehind {
        val unit = 1.dp.toPx()
        val star = 8.5f * unit
        translate(left = size.width - star - 1f * unit, top = (size.height - star) / 2f) {
            with(painter) { draw(size = Size(star, star), colorFilter = ColorFilter.tint(FavoriteGold)) }
        }
    }
}

/** D-pad cursor: 2dp primary outline around the row. */
@Composable
private fun Modifier.tvFocusOutline(focused: Boolean): Modifier =
    if (focused) border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)) else this

/**
 * Start padding of a list row's content: the default 8dp widened so the equaliser fits between
 * the focus outline (2dp, TV) and the text without touching either.
 */
private val listRowStartPadding = 12.dp

/**
 * Category/day rows: the cursor outline, plus the in-effect bar while the cursor is elsewhere.
 * The marker must be built on the empty `Modifier`: an unqualified call would prepend this whole
 * receiver chain again (re-applying the row's padding and background).
 */
@Composable
private fun Modifier.tvColumnCues(focused: Boolean, active: Boolean): Modifier =
    tvFocusOutline(focused)
        .then(if (active && !focused) Modifier.tvActiveMarker(MaterialTheme.colorScheme.primary) else Modifier)

/**
 * Index of the programme on air now; the next one to start if none is (an overnight gap), -1 if
 * the schedule has neither.
 */
private fun nowPlayingIndex(programs: List<Program>, nowSec: Long): Int {
    val onAir = programs.indexOfFirst { it.start <= nowSec && nowSec < it.end }
    return if (onAir >= 0) onAir else programs.indexOfFirst { it.start > nowSec }
}

/**
 * Scrolls so that [index] sits in the middle of the viewport (clamped by the list ends). The item
 * must already be laid out at the top of the viewport so its measured height is known. The
 * viewport is the list minus its content padding (on the phone, catch-up: the strip the panel's
 * bottom is about to give up); `layoutInfo.viewportSize` is the whole list.
 */
private suspend fun centreOnItem(state: LazyListState, index: Int) {
    val info = state.layoutInfo
    val viewport = info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding
    if (viewport <= 0) return
    val size = info.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: return
    state.scrollToItem(index, -((viewport - size) / 2))
}

/**
 * Height in px of a one-line programme row: the name's bodyMedium line plus the row's vertical
 * padding (8dp inside, 2dp around; keep in step with the row in [EpgContent]). The on-air row is
 * put mid-list before anything is laid out, when no row has a measured height yet; a two-line row
 * then sits half a line below centre, which does not read as off-centre.
 */
@Composable
private fun progRowHeightPx(): Int = with(LocalDensity.current) {
    (MaterialTheme.typography.bodyMedium.lineHeight.toDp() + 20.dp).roundToPx()
}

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

@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ChannelPanel(
    vm: AppViewModel,
    channels: List<Channel>,
    panelOpen: Boolean,
    epgPrograms: List<Program>,
    onPlayChannel: () -> Unit,
    onPlayCatchup: (Program) -> Unit,
    tvMode: Boolean = false,
    /** TV：本次面板会话是否聚焦节目单（菜单键开=真，OK 开=假；随面板关闭复位） */
    tvFocusEpg: Boolean = false,
    /** TV：面板当前可见可交互（设置面板打开时频道面板暂避滑出，行必须失焦——
     *  Compose 焦点搜索按布局坐标找候选，屏外的行若可聚焦会被 D-pad 误入） */
    tvInteractive: Boolean = true,
    /** TV：最左列（分类列）是否持有焦点——焦点已到面板左缘，再按左键=收面板 */
    tvLeftEdgeFocused: (Boolean) -> Unit = {},
    /** TV：面板整体是否持有焦点——焦点不在面板内（如收藏清空后焦点行消失）时
     *  左键兜底收面板，避免"焦点丢了退不出面板" */
    tvPanelFocused: (Boolean) -> Unit = {},
    /** TV：最右列（日期列）是否持有焦点——焦点已到面板右缘，再按右键=跳设置按钮 */
    tvRightEdgeFocused: (Boolean) -> Unit = {},
    /** TV：左退兜底目标（当前分类行）——节目单按左且频道列表为空时跳过去 */
    tvLeftFallbackFocus: FocusRequester? = null,
    /** Phone: height the open panel's bottom gives up to the catch-up control bar (0 while live).
     *  The channel list and the schedule are centred against that lifted viewport; the closed
     *  panel is laid out un-lifted. */
    bottomLift: Dp = 0.dp,
    /** Phone: the part of [bottomLift] the layout has not applied yet (the lift animates in after
     *  the panel opens). Both lists keep their final viewport from the first frame, so their
     *  anchoring is not clamped against the taller, still un-lifted list. */
    bottomLiftPending: Dp = 0.dp,
) {
    val current by vm.currentChannel
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val channelListState = rememberLazyListState()
    // The on-air marker only animates while the panel is actually on screen
    val markerAnimated = if (tvMode) tvInteractive else panelOpen
    val curRowFocus = remember { FocusRequester() } // TV：OK 开面板聚焦当前频道行
    val catRowFocus = remember { FocusRequester() } // 当前分类行：频道列左退目标+开面板空列表时的落焦兜底
    // TV original-path memory of the channel column: row-level requesters keyed by uuid + the row
    // the cursor left last (re-used when the panel is re-opened without zapping)
    val chanRowFocuses = remember { mutableMapOf<String, FocusRequester>() }
    var lastFocusedChan by remember { mutableStateOf<String?>(null) }
    // TV: the list is anchored to the playing channel once per channel. Re-opening the panel
    // without zapping keeps where the user left it (category, scroll, focused row).
    var anchoredChannel by remember { mutableStateOf<String?>(null) }
    var reopenedInPlace by remember { mutableStateOf(false) }
    // TV: the channel row the cursor rests on. While set, the programme column previews its
    // schedule; null = follow the playing channel (cursor in the category column, panel closed).
    var previewUuid by remember { mutableStateOf<String?>(null) }

    // TV：面板打开边沿聚焦（全屏根节点做方向搜索无候选，必须显式落焦；
    // 菜单键路径的节目单聚焦由 EpgContent 的 tvFocusEpg 处理）
    LaunchedEffect(panelOpen) {
        if (tvMode && !panelOpen) previewUuid = null // off-stage the schedule tracks the playing channel again
        if (tvMode && panelOpen && !tvFocusEpg) {
            kotlinx.coroutines.delay(300) // 等滑出动画 + 频道列表定位
            // Re-opened in place: back to the row the cursor left. Otherwise the playing row.
            val last = if (reopenedInPlace) lastFocusedChan?.let { chanRowFocuses[it] } else null
            // requestFocus() returns Unit here; it only reports failure by throwing (target disposed)
            val placed = last?.let { runCatching { it.requestFocus() }.isSuccess } ?: false
            // 列表为空（如停在收藏空分类）时 curRowFocus 不存在——退回当前分类行，
            // 否则焦点留在面板外根节点，面板内方向键全部失灵
            if (!placed && runCatching { curRowFocus.requestFocus() }.isFailure) {
                runCatching { catRowFocus.requestFocus() }
            }
        }
    }

    Column(
        modifier = Modifier
            .width(648.dp)
            .fillMaxHeight()
            .background(Color(0xB3101014))
            .onFocusChanged { tvPanelFocused(it.hasFocus) }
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
                    // TV: re-anchored only after a zap; until then the list stays where it was left
                    val inPlace = tvMode && anchoredChannel == cur.uuid
                    reopenedInPlace = inPlace
                    // TV: re-opened in place → the programme column previews the row the cursor is
                    // about to return to, right away (no flash of the playing channel's schedule).
                    // The menu-key entry always opens on the channel actually playing.
                    previewUuid = if (tvMode && inPlace && !tvFocusEpg) lastFocusedChan else null
                    if (!inPlace) {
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
                        // Land the playing channel mid-list, with context above it (on TV the
                        // cursor's way back). The first scroll puts the row at the top of the
                        // viewport so its height is known; both are instant, nothing visible moves.
                        if (idx >= 0) {
                            channelListState.scrollToItem(idx)
                            centreOnItem(channelListState, idx)
                        }
                        anchoredChannel = cur.uuid
                    }
                }
            }

            // TV：焦点浏览分类即实时预览（列表跟随刷新、滚到顶），无需 OK 确认
            LaunchedEffect(catSelected) {
                if (tvMode && panelOpen) channelListState.scrollToItem(0)
            }
            LazyColumn(
                modifier = Modifier
                    .width(56.dp)
                    .fillMaxHeight()
                    // 不挂 focusRestorer：无历史时它会拒绝焦点进入（首次 LEFT 进不来）
                    .onFocusChanged {
                        tvLeftEdgeFocused(it.hasFocus)
                        // TV: browsing categories replaces the channel list, so the programme
                        // column goes back to the channel actually playing
                        if (tvMode && it.hasFocus) previewUuid = null
                    },
            ) {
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
                                    tvMode && focused -> Color.White.copy(alpha = 0.12f)
                                    tvMode -> Color.Transparent
                                    active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                    else -> Color.Transparent
                                }
                            )
                            // TV: the category in effect keeps a short bar while the cursor is elsewhere
                            .tvColumnCues(focused = tvMode && focused, active = tvMode && active)
                            .then(if (active) Modifier.focusRequester(catRowFocus) else Modifier)
                            .onFocusChanged {
                                focused = it.isFocused
                                // TV：焦点即选择——浏览到哪个分类右侧立即预览（焦点不跳走）
                                if (tvMode && it.isFocused && tvInteractive) {
                                    catSelected = if (cat == "全部") null else cat
                                }
                            }
                            .clickable(enabled = tvInteractive) { catSelected = if (cat == "全部") null else cat }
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
            // 原路返回（手写）：记录最后聚焦的频道行，焦点从别的列回到本列时恢复它。
            // （focusRestorer 在此 Compose 版本与 LazyColumn 组合会崩溃/拒绝进入，弃用）
            // (chanRowFocuses / lastFocusedChan live at the top of the panel: the open-focus logic needs them)
            var chanColHadFocus by remember { mutableStateOf(false) }
            // "Original path" only applies when the cursor comes back from a sibling column within
            // this panel session. The first focus of a session is the open placement (the playing
            // row, or the remembered row when re-opened in place) and must not be pulled back to a
            // row remembered from the previous session — which is often still in view now that the
            // playing row lands mid-list.
            var chanFirstFocus by remember(panelOpen) { mutableStateOf(true) }
            val chanScope = rememberCoroutineScope()
            // TV：按左不走几何搜索（频道行与分类行 y 对齐无语义，会误落"全部"并切走列表）——
            // KeyDown 吞掉、KeyUp 直接聚焦当前分类行（catRowFocus），落点恒为所属分类
            var chanLeftArmed by remember { mutableStateOf(false) }
            LazyColumn(
                state = channelListState,
                modifier = Modifier
                    .width(184.dp)
                    .fillMaxHeight()
                    .then(
                        if (tvMode) {
                            Modifier.onPreviewKeyEvent { e ->
                                when {
                                    e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft && tvInteractive -> {
                                        chanLeftArmed = true; true
                                    }
                                    e.type == KeyEventType.KeyUp && chanLeftArmed && e.key == Key.DirectionLeft -> {
                                        chanLeftArmed = false
                                        runCatching { catRowFocus.requestFocus() }
                                        true
                                    }
                                    else -> false
                                }
                            }
                        } else Modifier
                    )
                    .onFocusChanged { st ->
                        if (st.hasFocus && !chanColHadFocus) {
                            if (!chanFirstFocus) {
                                lastFocusedChan?.let { u ->
                                    chanScope.launch { runCatching { chanRowFocuses[u]?.requestFocus() } }
                                }
                            }
                            chanFirstFocus = false
                        }
                        chanColHadFocus = st.hasFocus
                    },
                // Phone, catch-up: the panel's bottom is still rising when the list is first laid
                // out (see the schedule list below); keep the viewport it will end up with
                contentPadding = PaddingValues(bottom = bottomLiftPending),
            ) {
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
                    val eqPhase = if (isCur && markerAnimated) rememberEqualizerPhase() else remember { mutableStateOf(0f) }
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
                    val rowFocus = remember { FocusRequester().also { fr -> chanRowFocuses[ch.uuid] = fr } }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                when {
                                    // TV: the fill is the D-pad cursor's alone; "on air" is the equaliser below
                                    tvMode && focused -> Color.White.copy(alpha = 0.12f)
                                    tvMode -> Color.Transparent
                                    isCur -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                    else -> Color.Transparent
                                }
                            )
                            .tvFocusOutline(tvMode && focused)
                            .then(if (isCur) Modifier.tvEqualizer(MaterialTheme.colorScheme.primary, markerAnimated) { eqPhase.value } else Modifier)
                            .focusRequester(rowFocus)
                            .onFocusChanged {
                                focused = it.isFocused
                                if (it.isFocused) {
                                    lastFocusedChan = ch.uuid
                                    // TV: the cursor's row is what the programme column previews
                                    if (tvMode) previewUuid = ch.uuid
                                }
                            }
                            .then(
                                if (tvMode) {
                                    // OK 短按=换台；按住 400ms=收藏（定时器触发，与手机端 onPress 同构，
                                    // 不依赖 KeyUp 到达时序）
                                    (if (isCur) Modifier.focusRequester(curRowFocus) else Modifier)
                                        .focusable(tvInteractive)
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
                            .padding(start = listRowStartPadding, top = 8.dp, end = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            ch.num.ifBlank { "—" },
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (tvMode && isCur) FontWeight.SemiBold else null,
                            // a favourite shows its star after the number
                            modifier = Modifier.width(36.dp).then(if (ch.favorite) Modifier.favoriteMarker() else Modifier),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                ch.name,
                                color = if (isCur) MaterialTheme.colorScheme.primary else Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (tvMode && isCur) FontWeight.SemiBold else null,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            vm.nowMap.value[ch.uuid]?.let {
                                Text(
                                    // TV: the on-air row's programme line carries a play glyph
                                    if (tvMode && isCur) "▶ ${it.name}" else it.name,
                                    color = if (tvMode && isCur) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.5f),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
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
                tvInteractive = tvInteractive,
                tvRightEdgeFocused = tvRightEdgeFocused,
                tvLeftFallbackFocus = catRowFocus,
                tvPullBack = {
                    lastFocusedChan?.let { u ->
                        chanScope.launch { runCatching { chanRowFocuses[u]?.requestFocus() } }
                    }
                },
                // TV: preview the cursor's channel (null when it is the playing channel or none)
                tvOwner = previewUuid?.let { u -> channels.firstOrNull { it.uuid == u } },
                bottomLift = bottomLift,
                bottomLiftPending = bottomLiftPending,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun EpgContent(
    vm: AppViewModel,
    epgPrograms: List<Program>,
    panelOpen: Boolean,
    onPlayCatchup: (Program) -> Unit,
    modifier: Modifier = Modifier,
    tvMode: Boolean = false,
    tvFocusEpg: Boolean = false,
    tvInteractive: Boolean = true,
    tvRightEdgeFocused: (Boolean) -> Unit = {},
    /** TV：左退兜底目标（当前分类行）——节目单按左且频道列表为空时跳过去 */
    tvLeftFallbackFocus: FocusRequester? = null,
    /** TV：光标停着的频道行——节目单改为预览它（null = 跟正在播放的频道） */
    tvOwner: Channel? = null,
    /** TV：把焦点拉回光标来的那个频道行（节目单列有焦点时要换数据，得先把焦点挪走） */
    tvPullBack: (() -> Unit)? = null,
    /** Phone: the open panel's bottom lift for the catch-up control bar (0 while live); see
     *  ChannelPanel's bottomLift */
    bottomLift: Dp = 0.dp,
    /** Phone: the part of [bottomLift] the layout has not applied yet; see bottomLiftPending */
    bottomLiftPending: Dp = 0.dp,
) {
    val current by vm.currentChannel
    // Whose schedule this column shows: on TV the row the cursor rests on, else the playing channel
    val owner = if (tvMode) (tvOwner ?: current) else current
    val ownerUuid = owner?.uuid
    // A cursor preview waits for the cursor to settle: holding a direction key sweeps many rows
    // a second and each would otherwise cost a request
    val previewing = tvMode && tvOwner != null && tvOwner.uuid != current?.uuid
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    // The on-air marker only animates while the panel is actually on screen
    val markerAnimated = if (tvMode) tvInteractive else panelOpen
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
    // TV：焦点首次进入节目单 → 转投定位行（正在播/正在看的节目）；
    // 同一面板会话只锚一次——从日期列返回不重置，浏览位置得以保持
    var epgColFocused by remember { mutableStateOf(false) }
    var anchorDone by remember { mutableStateOf(false) }
    // TV: the cursor was pulled out of the programme list for a schedule swap and has to be
    // returned once the new schedule is on screen
    var returnToEpg by remember { mutableStateOf(false) }
    // re-anchored per panel session and whenever the column switches to another channel's schedule
    LaunchedEffect(panelOpen, ownerUuid) { anchorDone = false }
    LaunchedEffect(epgColFocused) {
        if (tvMode && epgColFocused && tvInteractive && !anchorDone) {
            repeat(5) {
                if (runCatching { playingRowFocus.requestFocus() }.isSuccess) {
                    anchorDone = true
                    return@LaunchedEffect
                }
                kotlinx.coroutines.delay(200)
            }
        }
    }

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
        var dateSelected by remember(ownerUuid, current?.uuid) { mutableStateOf<String?>(null) }
        val todayFull = dates[1].second
        val sel = dateSelected ?: todayFull
        // Whose schedule is on screen right now (the data's real owner) and the rows themselves:
        // both read straight from the VM so they are always in step. The epgPrograms parameter
        // is what triggers the recomposition (it is collected a frame later than the state).
        val shownUuid = vm.epgChannel.value
        val shownDate = vm.epg.value?.date
        val shownPrograms = vm.epg.value?.programs ?: epgPrograms
        // One list position per schedule (channel and day), and per panel session while on
        // today, starting with the now-playing programme mid-list (the day runs bottom-to-top:
        // later programmes above it, earlier ones below). A position shared across schedules made
        // the new channel's rows appear first at the previous channel's scroll offset and jump to
        // the anchor ~50ms later, on every cursor preview and on every open: that two-step move
        // read as a jitter. Keyed on the day too: when today's schedule arrives after a day
        // switch, it is the first frame of the new data that must sit on the now-playing row. On
        // other days the previous index is carried over, as before.
        val onToday = sel == todayFull
        val listStateHolder = remember { arrayOfNulls<LazyListState>(1) }
        // Height of the list viewport as laid out while the panel is closed. A plain box written
        // from layout and read only when a position is created: the panel is always composed, so
        // the list has been measured by the time a schedule lands. Snapshot state here would
        // recompose this scope on every scroll.
        val listViewport = remember { intArrayOf(0) }
        val rowHeightPx = progRowHeightPx()
        // Phone, catch-up: an open panel raises its bottom for the control bar, so the viewport
        // the rows are seen in is the closed one minus that lift.
        val liftPx = with(LocalDensity.current) { bottomLift.roundToPx() }
        val progListState = remember(shownUuid, shownDate, onToday && panelOpen) {
            val index = if (onToday) {
                nowPlayingIndex(shownPrograms, System.currentTimeMillis() / 1000)
            } else {
                listStateHolder[0]?.firstVisibleItemIndex ?: 0
            }
            // Centring is part of the position, not a scroll afterwards, so the first frame of
            // every schedule is already in place. The list ends clamp it as usual: with little
            // left to come the schedule opens at its top, with little already gone at its bottom.
            val viewport = listViewport[0] - if (panelOpen) liftPx else 0
            val centre = ((viewport - rowHeightPx) / 2).coerceAtLeast(0)
            LazyListState(
                firstVisibleItemIndex = index.coerceAtLeast(0),
                firstVisibleItemScrollOffset = if (onToday && index >= 0) -centre else 0,
            ).also { listStateHolder[0] = it }
        }

        // 该频道的所选日期（null=今天）。TV 光标预览等光标停稳再加载。
        LaunchedEffect(ownerUuid, dateSelected) {
            owner?.let {
                if (previewing) kotlinx.coroutines.delay(EPG_PREVIEW_SETTLE_MS)
                // Another channel's schedule replaces every row of the list at once. With the
                // cursor inside the list that disposes the focused row, and Compose then moves
                // focus to the next focusable node anywhere (a category row in practice, which
                // also drops the preview). Pull the cursor back to the channel row it came from
                // and return it once the new schedule is in place.
                if (tvMode && epgColFocused && tvPullBack != null) {
                    returnToEpg = true
                    tvPullBack()
                    kotlinx.coroutines.withTimeoutOrNull(500) { snapshotFlow { epgColFocused }.first { !it } }
                }
                vm.loadEpg(it.uuid, dateSelected)
            }
        }

        // 面板打开期间每 30 秒重拉当前日期（配合服务端按需刷新，回看角标分钟级出现）
        LaunchedEffect(ownerUuid, sel) {
            while (true) {
                kotlinx.coroutines.delay(30_000)
                owner?.let { vm.loadEpg(it.uuid, sel, fresh = true) }
            }
        }

        // Once the selected day's schedule is on screen, hand the cursor back to the on-air row if
        // it was pulled out of the programme list for that swap (waited for on the panel-open edge
        // and on a channel/preview change, in step with the channel list's anchoring). The list
        // position itself was fixed when it was created (see progListState), so nothing scrolls
        // here: polling refreshes and browsing while the panel is open never re-anchor it.
        LaunchedEffect(panelOpen, sel, ownerUuid) {
            if (panelOpen && sel == todayFull) {
                // Wait for the selected day's data, matching channel and day both: when switching
                // back to today the previous day's data is still on screen, and matching the
                // channel alone would focus on that. Poll the VM's StateFlow (the snapshot system
                // does not track Compose parameters; a snapshotFlow here once kept reading the list
                // captured at launch).
                val uuid = ownerUuid
                val ready = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                    while (!(vm.epgChannel.value == uuid && vm.epg.value?.date == sel)) {
                        kotlinx.coroutines.delay(100)
                    }
                    true
                } == true
                kotlinx.coroutines.delay(50) // wait for the rows to be laid out
                if (returnToEpg) {
                    returnToEpg = false
                    // only on the channel's own, laid-out schedule (the playing row is on screen)
                    if (ready) runCatching { playingRowFocus.requestFocus() }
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
                    // 完整日期信息集中在左栏头部。TV 端前面再冠以频道名：光标预览别的频道后，
                    // 这一栏不再属于正在播放的那个频道。名字跟随屏幕上的数据（epgChannel）
                    // 而不是请求的对象，加载失败时也不会张冠李戴；预览别的频道时用主题色。
                    val shownName = if (tvMode) vm.channels.value.firstOrNull { it.uuid == shownUuid }?.name else null
                    val previewShown = tvMode && shownUuid != null && shownUuid != current?.uuid
                    Text(
                        buildAnnotatedString {
                            if (shownName != null) {
                                withStyle(
                                    SpanStyle(
                                        color = if (previewShown) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.6f),
                                        fontWeight = if (previewShown) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                ) {
                                    append(shownName)
                                    append(" · ")
                                }
                            }
                            append("${meta?.first ?: ""} · ${meta?.second ?: ""} ${meta?.third ?: ""}")
                        },
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // 原路返回（手写）：记录最后聚焦的节目行，回到本列时恢复
                    val progRowFocuses = remember { mutableMapOf<String, FocusRequester>() }
                    var lastFocusedProg by remember { mutableStateOf<String?>(null) }
                    var progColHadFocus by remember { mutableStateOf(false) }
                    // As with the channel column: no "original path" on the first focus of a panel
                    // session — that one belongs to the anchor on the playing programme row
                    var progFirstFocus by remember(panelOpen) { mutableStateOf(true) }
                    // 本次按键导致焦点进入本列（区别于"卡在本列没动"——后者才触发左退兜底）
                    var enteredThisPress by remember { mutableStateOf(false) }
                    val progScope = rememberCoroutineScope()
                    // 换成别的频道的节目单后，这一列记住的节目行属于上一份，作废
                    LaunchedEffect(ownerUuid) {
                        lastFocusedProg = null
                        enteredThisPress = false
                    }
                    LazyColumn(
                        state = progListState,
                        modifier = Modifier
                            .weight(1f)
                            .onSizeChanged { if (!panelOpen) listViewport[0] = it.height }
                            .onFocusChanged { st ->
                                epgColFocused = st.hasFocus
                                if (st.hasFocus && !progColHadFocus) {
                                    enteredThisPress = true
                                    if (!progFirstFocus) {
                                        lastFocusedProg?.let { k ->
                                            progScope.launch { runCatching { progRowFocuses[k]?.requestFocus() } }
                                        }
                                    }
                                    progFirstFocus = false
                                }
                                progColHadFocus = st.hasFocus
                            }
                            // 左退兜底：KeyUp 冒泡回到本列=焦点没移动（频道列表为空无处去），
                            // 跳到分类列当前行，层退链不断（正常左移时 KeyUp 路径不含本列，不触发）
                            .onKeyEvent { e ->
                                if (tvMode && tvLeftFallbackFocus != null &&
                                    e.type == KeyEventType.KeyUp && e.key == Key.DirectionLeft
                                ) {
                                    if (enteredThisPress) {
                                        // 这次的 LEFT 正是把焦点带进本列的按键，不是卡住——放行
                                        enteredThisPress = false
                                        false
                                    } else {
                                        runCatching { tvLeftFallbackFocus.requestFocus() }
                                        true
                                    }
                                } else false
                            },
                        // Phone, catch-up: the panel's bottom is still rising when the list is first
                        // laid out; this keeps the viewport it will end up with from that first frame
                        contentPadding = PaddingValues(bottom = bottomLiftPending),
                    ) {
                        if (shownPrograms.isEmpty()) {
                            item {
                                Text(
                                    "该日暂无节目单",
                                    color = Color.White.copy(alpha = 0.5f),
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                        items(shownPrograms, key = { "${it.start}-${it.name}" }) { p ->
                            val catchup = p.catchupUrl
                            val playing = p.start <= nowSec && nowSec < p.end
                            val eqPhase = if (playing && markerAnimated) rememberEqualizerPhase() else remember { mutableStateOf(0f) }
                            var focused by remember { mutableStateOf(false) }
                            val progKey = "${p.start}-${p.name}"
                            val rowFocus = remember { FocusRequester().also { fr -> progRowFocuses[progKey] = fr } }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        when {
                                            // TV: the fill is the D-pad cursor's alone; "on air" is the equaliser below
                                            tvMode && focused -> Color.White.copy(alpha = 0.12f)
                                            tvMode -> Color.Transparent
                                            playing -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                            else -> Color.Transparent
                                        }
                                    )
                                    .tvFocusOutline(tvMode && focused)
                                    .then(if (playing) Modifier.tvEqualizer(MaterialTheme.colorScheme.primary, markerAnimated) { eqPhase.value } else Modifier)
                                    .focusRequester(rowFocus)
                                    .onFocusChanged {
                                        focused = it.isFocused
                                        if (it.isFocused) lastFocusedProg = progKey
                                    }
                                    .then(
                                        if (tvMode) {
                                            (if (playing) Modifier.focusRequester(playingRowFocus) else Modifier)
                                                .focusable(tvInteractive)
                                                .onPreviewKeyEvent { e ->
                                                    val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter
                                                    when {
                                                        // 吞掉 KeyDown 防误触发，KeyUp 短按播放回看
                                                        e.type == KeyEventType.KeyDown && isOk -> true
                                                        e.type == KeyEventType.KeyUp && isOk -> {
                                                            if (catchup != null) onPlayCatchup(p); true
                                                        }
                                                        else -> false
                                                    }
                                                }
                                        } else {
                                            Modifier.clickable(enabled = catchup != null) { onPlayCatchup(p) }
                                        }
                                    )
                                    .padding(start = listRowStartPadding, top = 8.dp, end = 8.dp, bottom = 8.dp),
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
                                    fontWeight = if (tvMode && playing) FontWeight.SemiBold else null,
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
            // TV：日期列是面板最右栏，按右键显式跳到面板外的设置按钮
            // （默认方向搜索跨不过这段距离，focusProperties 手动指定出口）
            // TV：日期列是面板右缘，hasFocus 上报——右缘再按右键=跳设置按钮
            // 原路返回（手写）：记录最后聚焦的日期行
            // The day on the player, marked in this column like the playing channel in its list:
            // today while live, otherwise the catch-up programme's own day
            val dayFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }
            val playingDate = if (vm.isLive.value) todayFull else vm.catchupProgram.value?.let { dayFmt.format(Date(it.start * 1000)) }
            val dateRowFocuses = remember { mutableMapOf<String, FocusRequester>() }
            var lastFocusedDate by remember { mutableStateOf<String?>(null) }
            var dateColHadFocus by remember { mutableStateOf(false) }
            val dateScope = rememberCoroutineScope()
            LazyColumn(
                modifier = Modifier
                    .width(84.dp)
                    .fillMaxHeight()
                    .onFocusChanged { st ->
                        tvRightEdgeFocused(st.hasFocus)
                        if (st.hasFocus && !dateColHadFocus) {
                            lastFocusedDate?.let { d ->
                                dateScope.launch { runCatching { dateRowFocuses[d]?.requestFocus() } }
                            }
                        }
                        dateColHadFocus = st.hasFocus
                    },
                userScrollEnabled = false,
            ) {
                items(dates, key = { it.second }) { (label, date, _) ->
                    val active = date == sel
                    val playing = date == playingDate
                    var focused by remember { mutableStateOf(false) }
                    val eqPhase = if (playing && markerAnimated) rememberEqualizerPhase() else remember { mutableStateOf(0f) }
                    val rowFocus = remember { FocusRequester().also { fr -> dateRowFocuses[date] = fr } }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                when {
                                    tvMode && focused -> Color.White.copy(alpha = 0.12f)
                                    tvMode -> Color.Transparent
                                    active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                    else -> Color.Transparent
                                }
                            )
                            // TV: the day in effect keeps a short bar while the cursor is elsewhere,
                            // except on the day on the player, whose equaliser takes that spot
                            .tvColumnCues(focused = tvMode && focused, active = tvMode && active && !playing)
                            .then(if (playing) Modifier.tvEqualizer(MaterialTheme.colorScheme.primary, markerAnimated) { eqPhase.value } else Modifier)
                            .focusRequester(rowFocus)
                            .onFocusChanged {
                                focused = it.isFocused
                                if (it.isFocused) lastFocusedDate = date
                            }
                            .clickable(enabled = tvInteractive) { dateSelected = date }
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
