package io.github.septrum101.iptv.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.septrum101.iptv.app.AppViewModel
import kotlinx.coroutines.launch

/**
 * 手机/TV 共享的设置面板（右侧滑入，视觉 1:1 单源维护）。
 *
 * 与频道面板同一套交互语言：分组卡片 + 行式控件、TV 行焦点高亮、OK=激活整行。
 * 内容按风险分三组：
 *  - 显示：安全高频，开关即时生效；
 *  - 连接：危险低频，显式「保存并验证」杜绝敲错静默断流；TV 由配对码管理连接，只读展示；
 *  - 电视配对：一次性授权动作，仅手机端（生成方）。
 *
 * `tvMode=false`（手机）：触摸交互，连接可编辑。
 * `tvMode=true`（TV）：D-pad 交互，打开后初始焦点落第一行开关。
 */
@Composable
fun SettingsPanel(
    vm: AppViewModel,
    open: Boolean,
    tvMode: Boolean,
    onClose: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by vm.settings
    val scope = rememberCoroutineScope()
    var showLogoutConfirm by remember { mutableStateOf(false) }

    // 连接状态：面板打开即静默验证当前配置（保存成功/配置变化也会触发重验）
    var connState by remember { mutableStateOf<ConnState>(ConnState.Unknown) }
    LaunchedEffect(open, settings.serverUrl, settings.token) {
        if (open) {
            if (!settings.configured) connState = ConnState.Unconfigured
            else {
                connState = ConnState.Checking
                vm.testConnection(settings.serverUrl, settings.token) { r ->
                    connState = if (r.isSuccess) ConnState.Ok
                    else ConnState.Fail(r.exceptionOrNull()?.message)
                }
            }
        }
    }

    val slide by animateFloatAsState(if (open) 0f else 1f, tween(220), label = "settingsSlide")
    Column(
        modifier = modifier
            .width(if (tvMode) 460.dp else 400.dp)
            .fillMaxHeight()
            .graphicsLayer {
                // 滑出后移到屏幕右外，点击/焦点不会再落在面板上（与频道面板同构）
                translationX = (size.width + 100f) * slide
                alpha = 1f - slide
            }
            .background(Color(0xF2101016))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        // 标题行
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Settings, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "设置",
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            SettingsCloseButton(onClose, tvMode, enabled = open)
        }

        Column(
            Modifier
                .weight(1f)
                .imePadding()
                .verticalScroll(rememberScrollState()),
        ) {
            // ---- 显示：安全高频，即时生效 ----
            SettingsGroup("显示") {
                SettingSwitchRow(
                    icon = Icons.Filled.Schedule,
                    label = "24 小时时间",
                    checked = settings.showClock,
                    onToggle = { vm.saveDisplay(it, settings.showBattery) },
                    tvMode = tvMode,
                    open = open,
                    initialFocus = true,
                )
                SettingSwitchRow(
                    icon = Icons.Filled.BatteryFull,
                    label = "电量显示",
                    checked = settings.showBattery,
                    onToggle = { vm.saveDisplay(settings.showClock, it) },
                    tvMode = tvMode,
                    open = open,
                )
            }

            // ---- 连接：危险低频 ----
            SettingsGroup("连接") {
                ConnStatusRow(connState, settings.serverUrl)
                if (!tvMode) {
                    // 手机端：显式保存 + 连接验证（与登录页行为对齐）
                    var serverInput by remember(settings.serverUrl) { mutableStateOf(settings.serverUrl) }
                    var tokenInput by remember(settings.token) { mutableStateOf(settings.token) }
                    var tokenVisible by remember { mutableStateOf(false) }
                    var saveState by remember { mutableStateOf<SaveState>(SaveState.Idle) }
                    // 重新编辑即清除上次结果（✓/错误提示不再悬挂）
                    LaunchedEffect(serverInput, tokenInput) { saveState = SaveState.Idle }

                    val fieldColors = OutlinedTextFieldDefaults.colors(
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
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        OutlinedTextField(
                            value = serverInput,
                            onValueChange = { serverInput = it },
                            label = { Text("服务器地址", style = MaterialTheme.typography.bodySmall) },
                            placeholder = { Text("http://10.0.0.249:8888", color = Color.White.copy(alpha = 0.3f), style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth(),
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
                                IconButton(onClick = { tokenVisible = !tokenVisible }) {
                                    Icon(
                                        if (tokenVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        if (tokenVisible) "隐藏令牌" else "显示令牌",
                                        tint = Color.White.copy(alpha = 0.7f),
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            },
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                saveState = SaveState.Testing
                                vm.testConnection(serverInput.trim(), tokenInput.trim()) { r ->
                                    r.onSuccess {
                                        vm.saveConnection(serverInput, tokenInput)
                                        saveState = SaveState.Saved
                                    }.onFailure { saveState = SaveState.Err(it.message ?: "连接失败") }
                                }
                            },
                            enabled = serverInput.isNotBlank() && tokenInput.isNotBlank() && saveState != SaveState.Testing,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (saveState == SaveState.Testing) {
                                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text("保存并验证")
                        }
                        when (val s = saveState) {
                            is SaveState.Saved -> Text(
                                "✓ 已保存，连接正常",
                                color = OkGreen,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                            )
                            is SaveState.Err -> Text(
                                "保存失败：${s.msg}",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                            )
                            else -> {}
                        }
                    }
                } else {
                    // TV：连接由配对码管理，只读展示（TextField 会吃掉方向键焦点，不可编辑）
                    SettingValueRow("服务器", settings.serverUrl.ifBlank { "未配置" })
                    SettingValueRow(
                        "令牌",
                        if (settings.token.isBlank()) "未配置"
                        else "•••• ${settings.token.takeLast(4)}",
                    )
                    Text(
                        "令牌由配对时自动配置",
                        color = Color.White.copy(alpha = 0.4f),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            // ---- 电视配对：一次性授权动作，仅手机端（生成方） ----
            if (!tvMode) {
                SettingsGroup("电视配对") {
                    var tvCode by remember { mutableStateOf<String?>(null) }
                    var tvCodeTotal by remember { mutableIntStateOf(1) }
                    var tvCodeLeft by remember { mutableIntStateOf(0) }
                    var pairLoading by remember { mutableStateOf(false) }
                    var tvCodeErr by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(tvCode) {
                        while (tvCodeLeft > 0) {
                            kotlinx.coroutines.delay(1_000)
                            tvCodeLeft -= 1
                            if (tvCodeLeft <= 0) tvCode = null
                        }
                    }
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Text(
                            "在电视端登录页输入配对码，可将电视登录到当前账号",
                            color = Color.White.copy(alpha = 0.5f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                pairLoading = true
                                scope.launch {
                                    vm.repo.tvCode()
                                        .onSuccess {
                                            tvCodeErr = null
                                            tvCode = it.code
                                            tvCodeTotal = it.expiresInSeconds.coerceAtLeast(1)
                                            tvCodeLeft = it.expiresInSeconds
                                        }
                                        .onFailure { tvCodeErr = it.message ?: it.toString() }
                                    pairLoading = false
                                }
                            },
                            enabled = !pairLoading,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (pairLoading) {
                                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (tvCode == null) "生成配对码" else "重新生成")
                        }
                        tvCodeErr?.let {
                            Text(
                                "生成失败：$it",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                            )
                        }
                        tvCode?.let { code ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                            ) {
                                Text(
                                    code.chunked(3).joinToString(" "),
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 8.sp,
                                )
                                Spacer(Modifier.height(8.dp))
                                // 倒计时线性条（与音量/亮度手势指示条同款自绘）
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.7f)
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color.White.copy(alpha = 0.15f)),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(tvCodeLeft.toFloat() / tvCodeTotal)
                                            .fillMaxHeight()
                                            .background(MaterialTheme.colorScheme.primary),
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "$tvCodeLeft 秒内有效 · 一次性使用",
                                    color = Color.White.copy(alpha = 0.5f),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }

            // ---- 退出登录：危险操作，二次确认 ----
            SettingsGroup("") {
                SettingDangerRow(
                    label = if (tvMode) "解除配对并退出" else "退出登录",
                    desc = "清除本机配置，回到登录页",
                    onClick = { showLogoutConfirm = true },
                    tvMode = tvMode,
                    open = open,
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }

    // 退出确认框（面板层级，不在滚动区内）
    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text(if (tvMode) "解除配对" else "退出登录") },
            text = {
                Text(
                    if (tvMode) "将保留服务器地址，仅清除令牌并返回登录页。"
                    else "将清除本机的服务器地址与令牌，返回登录页。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutConfirm = false
                    // TV keeps the server address: re-pairing then needs number keys only.
                    vm.logout(keepServer = tvMode)
                    onLogout()
                }) { Text("确认", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) { Text("取消") }
            },
        )
    }
}

/** 关闭按钮（TV 可聚焦，焦点高亮与面板行一致；面板收起时禁聚焦防焦点搜索误入）。 */
@Composable
private fun SettingsCloseButton(onClose: () -> Unit, tvMode: Boolean, enabled: Boolean) {
    var focused by remember { mutableStateOf(false) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .onFocusChanged { focused = it.isFocused }
            .background(
                if (tvMode && focused) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                else Color.Transparent,
                RoundedCornerShape(50),
            )
            .clickable(enabled = enabled) { onClose() },
    ) {
        Icon(Icons.Filled.Close, "关闭设置", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
    }
}

/** 分组卡片：分组标题（可空=纯卡片）+ 圆角容器（white 6% 叠色）。 */
@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        if (title.isNotBlank()) {
            Text(
                title,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        }
        Surface(shape = RoundedCornerShape(14.dp), color = Color.White.copy(alpha = 0.06f)) {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), content = content)
        }
    }
}

/** 连接状态行：● 已连接 · host / 验证中… / 连接失败 / 未配置。 */
@Composable
private fun ConnStatusRow(state: ConnState, serverUrl: String) {
    val (dot, text, color) = when (state) {
        ConnState.Checking -> Triple(Color.White.copy(alpha = 0.4f), "正在验证连接…", Color.White.copy(alpha = 0.6f))
        ConnState.Ok -> Triple(OkGreen, "已连接 · ${hostOf(serverUrl)}", OkGreen)
        is ConnState.Fail -> Triple(MaterialTheme.colorScheme.error, "连接失败${state.msg?.let { " · $it" } ?: ""}", MaterialTheme.colorScheme.error)
        ConnState.Unconfigured -> Triple(Color.White.copy(alpha = 0.4f), "未配置", Color.White.copy(alpha = 0.6f))
        ConnState.Unknown -> Triple(Color.White.copy(alpha = 0.4f), "", Color.White.copy(alpha = 0.6f))
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(50))
                .background(dot),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            color = color,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 设置开关行：手机=整行点击；TV=整行聚焦，OK 切换（与频道面板行交互一致）。 */
@Composable
private fun SettingSwitchRow(
    icon: ImageVector,
    label: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    tvMode: Boolean,
    open: Boolean,
    initialFocus: Boolean = false,
) {
    // 面板收起时不可聚焦（防 D-pad 焦点搜索误入屏外行，见 rowActivationModifier 注释）
    val rowFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    // TV：面板打开边沿聚焦第一行（面板常驻组合，Unit 键只会在首次组合误触发一次）
    LaunchedEffect(open) {
        if (tvMode && initialFocus && open) {
            kotlinx.coroutines.delay(250)
            runCatching { rowFocus.requestFocus() }
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .then(if (initialFocus) Modifier.focusRequester(rowFocus) else Modifier)
            .then(rowActivationModifier(tvMode, open) { onToggle(!checked) })
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Icon(icon, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        // 自绘小开关（M3 Switch 尺寸过大且可聚焦吞 Enter，两端统一自绘）
        SwitchPill(checked)
    }
}

/** 只读信息行（TV 连接信息）：label … value。 */
@Composable
private fun SettingValueRow(label: String, value: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 危险操作行（退出登录/解除配对）：红色文字，点击由调用方弹确认。 */
@Composable
private fun SettingDangerRow(label: String, desc: String, onClick: () -> Unit, tvMode: Boolean, open: Boolean) {
    var focused by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) MaterialTheme.colorScheme.error.copy(alpha = 0.15f) else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .then(rowActivationModifier(tvMode, open, onClick))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Icon(Icons.Filled.Logout, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Text(desc, color = Color.White.copy(alpha = 0.4f), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** 行激活方式：手机=点击；TV=整行聚焦，OK 短按激活（KeyDown 吞掉防误触发）。
 *  enabled=面板开合：面板滑出屏幕后行必须不可聚焦——Compose 焦点搜索按布局坐标
 *  而非渲染坐标找候选，隐藏行若可聚焦会被 D-pad 方向键误入（实测踩坑）。 */
private fun rowActivationModifier(tvMode: Boolean, enabled: Boolean, onActivate: () -> Unit): Modifier =
    if (tvMode) {
        Modifier
            .focusable(enabled)
            .onPreviewKeyEvent { e ->
                if (!enabled) return@onPreviewKeyEvent false
                val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter
                when {
                    e.type == KeyEventType.KeyDown && isOk -> true
                    e.type == KeyEventType.KeyUp && isOk -> { onActivate(); true }
                    else -> false
                }
            }
    } else {
        Modifier.clickable(enabled = enabled) { onActivate() }
    }

/** 自绘开关指示（纯展示，交互由行处理）。 */
@Composable
private fun SwitchPill(checked: Boolean) {
    Box(
        modifier = Modifier
            .width(40.dp)
            .height(22.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(if (checked) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.15f)),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .size(18.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Color.White),
        )
    }
}

/** 从 URL 提取 host 展示（http://10.0.0.249:8888 → 10.0.0.249）。 */
private fun hostOf(serverUrl: String): String =
    serverUrl.removePrefix("https://").removePrefix("http://").substringBefore('/').ifBlank { serverUrl }

private val OkGreen = Color(0xFF4CAF50)

private sealed interface ConnState {
    object Unknown : ConnState
    object Checking : ConnState
    object Ok : ConnState
    data class Fail(val msg: String?) : ConnState
    object Unconfigured : ConnState
}

private sealed interface SaveState {
    object Idle : SaveState
    object Testing : SaveState
    object Saved : SaveState
    data class Err(val msg: String) : SaveState
}
