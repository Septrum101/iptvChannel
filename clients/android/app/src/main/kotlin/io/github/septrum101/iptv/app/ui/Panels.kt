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

/** Fade container with its own scope (avoids the AnimatedVisibility ambiguity inside a nested RowScope). */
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
    /** TV: whether this panel session focuses the schedule (opened by Menu = true, by OK = false; reset when the panel closes) */
    tvFocusEpg: Boolean = false,
    /** TV: whether the panel is currently visible and interactive (while the settings panel is open
     *  the channel panel slides out of the way and its rows must not be focusable: Compose picks
     *  focus candidates by layout coordinates, so focusable off-screen rows can be entered by D-pad) */
    tvInteractive: Boolean = true,
    /** TV: whether the leftmost column (categories) holds focus: the cursor is at the panel's left edge, so Left again = close the panel */
    tvLeftEdgeFocused: (Boolean) -> Unit = {},
    /** TV: whether the panel as a whole holds focus. When focus is not in the panel (e.g. the
     *  focused row disappeared when the favourites were cleared), Left closes the panel as a
     *  fallback, so a lost focus never traps the user in it */
    tvPanelFocused: (Boolean) -> Unit = {},
    /** TV: whether the rightmost column (days) holds focus: the cursor is at the panel's right edge, so Right again = jump to the settings button */
    tvRightEdgeFocused: (Boolean) -> Unit = {},
    /** TV: fallback target for Left (the current category row), used when Left is pressed in the schedule and the channel list is empty */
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
    val curRowFocus = remember { FocusRequester() } // TV: opening with OK focuses the current channel row
    val catRowFocus = remember { FocusRequester() } // current category row: Left lands here from the channel column; focus fallback for an empty list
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

    // TV: focus is placed on the panel-open edge (a direction search from the full-screen root
    // finds no candidate, so it has to be explicit; focusing the schedule on the Menu path is
    // handled by tvFocusEpg in EpgContent)
    LaunchedEffect(panelOpen) {
        if (tvMode && !panelOpen) previewUuid = null // off-stage the schedule tracks the playing channel again
        if (tvMode && panelOpen && !tvFocusEpg) {
            kotlinx.coroutines.delay(300) // waits for the slide-in animation and the channel list anchoring
            // Re-opened in place: back to the row the cursor left. Otherwise the playing row.
            val last = if (reopenedInPlace) lastFocusedChan?.let { chanRowFocuses[it] } else null
            // requestFocus() returns Unit here; it only reports failure by throwing (target disposed)
            val placed = last?.let { runCatching { it.requestFocus() }.isSuccess } ?: false
            // With an empty list (e.g. resting on an empty Favourites category) curRowFocus does not
            // exist: fall back to the current category row, otherwise focus stays on the root outside
            // the panel and no direction key works inside it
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
            // ---- Left: the narrow category column (always composed) ----
            // Fixed category order: All, CCTV, 4K, Satellite, Local, then Other (unknown ones go last)
            val byCat = remember(channels) { channels.groupBy { it.category.ifBlank { "其他" } } }
            val grouped = remember(byCat) {
                val order = listOf("央视", "4K", "卫视", "本地", "其他")
                order.filter { byCat.containsKey(it) }.map { it to byCat[it]!! } +
                    byCat.filterKeys { it !in order }.map { it.key to it.value }
            }
            // The Favourites group (user-defined, persisted per token by the server) always comes right after All
            val favList = remember(channels) { channels.filter { it.favorite } }
            val cats = remember(grouped, favList) { listOf("全部" to channels, "收藏" to favList) + grouped }
            var catSelected by remember { mutableStateOf<String?>(null) } // null = All
            val shown = cats.firstOrNull { it.first == (catSelected ?: "全部") }?.second ?: channels
            val sorted = remember(shown) {
                shown.sortedBy { it.num.toIntOrNull() ?: Int.MAX_VALUE }
            }

            // The moment the panel opens it is anchored to the channel playing; if the current category
            // does not contain that channel, switch to the one it belongs to (unknown categories fall
            // back to All) first, then anchor.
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
                            // Switch to the channel's own category, or back to All if it is in none (All always contains it)
                            catSelected = byCat.keys.firstOrNull { it == cat }
                            kotlinx.coroutines.delay(50) // waits for the catSelected recomposition
                        }
                        // The scroll target is computed on the spot, independent of when remember(sorted) recomposes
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

            // TV: browsing the categories with the cursor previews them live (the list follows and scrolls to its top); no OK needed
            LaunchedEffect(catSelected) {
                if (tvMode && panelOpen) channelListState.scrollToItem(0)
            }
            LazyColumn(
                modifier = Modifier
                    .width(56.dp)
                    .fillMaxHeight()
                    // No focusRestorer here: with no history it refuses to let focus in (the first LEFT never enters)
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
                                // TV: the cursor is the selection: whichever category it rests on is previewed on the right at once (focus does not jump away)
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

            // ---- Right: channel list <-> schedule (the level below the current channel) ----
            // Middle column: the channel list (tapping any channel zaps to it; the schedule follows)
            // ---- Second level: the channel list (sorted by channel number, always composed) ----
            // Returning the way it came (hand-written): the last focused channel row is remembered and
            // restored when focus comes back to this column from another one.
            // (focusRestorer crashes with, or refuses to enter, a LazyColumn in this Compose version, so it is not used)
            // (chanRowFocuses / lastFocusedChan live at the top of the panel: the open-focus logic needs them)
            var chanColHadFocus by remember { mutableStateOf(false) }
            // "Original path" only applies when the cursor comes back from a sibling column within
            // this panel session. The first focus of a session is the open placement (the playing
            // row, or the remembered row when re-opened in place) and must not be pulled back to a
            // row remembered from the previous session — which is often still in view now that the
            // playing row lands mid-list.
            var chanFirstFocus by remember(panelOpen) { mutableStateOf(true) }
            val chanScope = rememberCoroutineScope()
            // TV: Left does not use the geometric search (channel rows lining up with category rows by y
            // means nothing, and it would land on All and switch the list away): KeyDown is swallowed and
            // KeyUp focuses the current category row (catRowFocus) directly, always landing on the
            // channel's own category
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
                                    // OK short press = zap to the channel; holding it for 400ms = favourite (timer-driven, the
                                    // same as onPress on the phone; does not depend on when KeyUp arrives)
                                    (if (isCur) Modifier.focusRequester(curRowFocus) else Modifier)
                                        .focusable(tvInteractive)
                                        .onPreviewKeyEvent { e ->
                                            val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter
                                            when {
                                                // Long-press state machine (works with real remotes and keyboard auto-repeat):
                                                //  - the first KeyDown (repeatCount == 0) starts a 350ms timer and marks the gesture unfinished
                                                //  - repeated KeyDowns are only swallowed; the timer is not reset
                                                //  - a KeyUp within 350ms = short press (zap); after that the timer has already fired the long press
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
                        // Resolution badge: 4K / HD (the UHD tier); SD gets none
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
            // Right column: the current channel's schedule (always composed, follows every zap)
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
    /** TV: fallback target for Left (the current category row), used when Left is pressed in the schedule and the channel list is empty */
    tvLeftFallbackFocus: FocusRequester? = null,
    /** TV: the channel row the cursor rests on: the schedule previews it instead (null = follow the channel playing) */
    tvOwner: Channel? = null,
    /** TV: pulls focus back to the channel row the cursor came from (to swap the data while the schedule column has focus, focus has to leave it first) */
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
    val playingRowFocus = remember { FocusRequester() } // TV: Menu focuses the programme on air

    // TV: entered by Menu: once the list is anchored on the programme on air, focus that row (rows are composed lazily, so retry until it can take focus)
    LaunchedEffect(panelOpen, tvFocusEpg) {
        if (tvMode && panelOpen && tvFocusEpg) {
            repeat(10) {
                if (runCatching { playingRowFocus.requestFocus() }.isSuccess) return@LaunchedEffect
                kotlinx.coroutines.delay(250)
            }
        }
    }

    // Minute-granularity clock: moves the "on air" highlight from row to row as time passes
    var nowSec by remember { mutableStateOf(System.currentTimeMillis() / 1000) }
    // TV: the first time focus enters the schedule it is handed to the anchor row (the programme
    // on air / being watched); once per panel session, so returning from the day column does not
    // reset it and the browsing position is kept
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
        // Two cascading columns: the day's programmes on the left (today by default, anchored on the
        // one on air) and the narrow day column on the right; switching day pushes the programme list
        // further left from the day column's left edge.
        // Day column order: tomorrow (preview), today, yesterday, the day before ... 7 days back (the
        // server's catch-up window)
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
        // The selected day; null = today (the default). A zap resets it to today.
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

        // The channel's selected day (null = today). A TV cursor preview waits for the cursor to settle before loading.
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

        // While the panel is open, re-fetch the current day every 30s (with the server's on-demand refresh, catch-up badges show up within minutes)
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
            // ---- Left: the day's programme list (pushed out from the day column's left edge) ----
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
                    // The full date sits in the left column's header. On TV the channel name is put in front of
                    // it: once the cursor previews another channel, this column no longer belongs to the channel
                    // playing. The name follows the data on screen (epgChannel), not the requested one, so it is
                    // never mislabelled when a load fails; it takes the primary colour while previewing.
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
                    // Returning the way it came (hand-written): the last focused programme row is remembered and restored when focus comes back to this column
                    val progRowFocuses = remember { mutableMapOf<String, FocusRequester>() }
                    var lastFocusedProg by remember { mutableStateOf<String?>(null) }
                    var progColHadFocus by remember { mutableStateOf(false) }
                    // As with the channel column: no "original path" on the first focus of a panel
                    // session — that one belongs to the anchor on the playing programme row
                    var progFirstFocus by remember(panelOpen) { mutableStateOf(true) }
                    // Whether this key press brought focus into this column (as opposed to being stuck here unmoved, which is what triggers the Left fallback)
                    var enteredThisPress by remember { mutableStateOf(false) }
                    val progScope = rememberCoroutineScope()
                    // Once another channel's schedule replaces this one, the programme row this column remembered belongs to the previous schedule and is discarded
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
                            // Left fallback: a KeyUp bubbling back up to this column means focus did not move (the
                            // channel list is empty, so there was nowhere to go): jump to the category column's current
                            // row so the chain of level exits is unbroken (on a normal move left the KeyUp path does not
                            // include this column, so it does not trigger)
                            .onKeyEvent { e ->
                                if (tvMode && tvLeftFallbackFocus != null &&
                                    e.type == KeyEventType.KeyUp && e.key == Key.DirectionLeft
                                ) {
                                    if (enteredThisPress) {
                                        // This LEFT is the very key that brought focus into the column, not a stuck one: let it through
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
                                                        // Swallow KeyDown to avoid misfires; the short press on KeyUp plays the catch-up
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

            // ---- Right: the narrow day column (short labels only; a fixed 9 items that do not fill
            // the screen, with dragging disabled so there is no stray scrolling) ----
            // TV: the day column is the panel's rightmost one; Right jumps explicitly to the settings
            // button outside the panel (the default direction search cannot cover that distance;
            // focusProperties names the exit by hand)
            // TV: the day column is the panel's right edge, reported through hasFocus: Right again at
            // the edge = jump to the settings button
            // Returning the way it came (hand-written): the last focused day row is remembered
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
