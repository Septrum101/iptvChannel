package io.github.septrum101.iptv.app.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.septrum101.iptv.app.AppViewModel

/** TV 登录页：配对码模式（遥控器数字键直输，满 6 位自动兑换），高级模式手输地址+令牌。 */
@Composable
fun TvLoginScreen(vm: AppViewModel, onLoggedIn: () -> Unit) {
    val initial by vm.settings
    var advanced by remember { mutableStateOf(false) }
    var server by remember(initial.serverUrl) { mutableStateOf(initial.serverUrl) }
    var code by remember { mutableStateOf("") }
    var token by remember(initial.token) { mutableStateOf(initial.token) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // 地址编辑态：已保存地址默认只读行（「修改」切入），无地址首次直接出输入框
    var editingServer by remember(initial.serverUrl) { mutableStateOf(initial.serverUrl.isBlank()) }
    var serverFieldFocused by remember { mutableStateOf(false) }
    val codeFocus = remember { FocusRequester() }
    val serverFocus = remember { FocusRequester() }

    fun submit() {
        if (busy) return
        if (server.isBlank()) {
            message = "请先填写服务器地址"
            code = ""
            return
        }
        busy = true
        message = null
        vm.redeemLogin(server, code) { ok, msg ->
            busy = false
            if (ok) onLoggedIn() else {
                // 失败清码待重输：配合自动提交，重试就是重新输 6 位
                message = msg
                code = ""
            }
        }
    }

    fun appendDigit(d: Char) {
        if (busy || code.length >= 6) return
        code += d
        if (code.length == 6) submit()
    }

    fun deleteLast() {
        if (!busy && code.isNotEmpty()) code = code.dropLast(1)
    }

    // BACK：高级模式→回配对码；地址框聚焦(IME已收)→焦点让给码位；配对码非空→删末位；否则交系统
    BackHandler(enabled = advanced || code.isNotEmpty() || serverFieldFocused) {
        when {
            advanced -> advanced = false
            serverFieldFocused -> codeFocus.requestFocus()
            else -> deleteLast()
        }
    }

    // 按键路由挂最外层（模式同 TvPlayerScreen）。地址输入框聚焦时放行数字/退格，
    // 让它们进输入框；其余焦点下数字键直输配对码。
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyUp || advanced || serverFieldFocused) return@onPreviewKeyEvent false
                when {
                    digitKeys.containsKey(e.key) -> { appendDigit(digitKeys.getValue(e.key)); true }
                    (e.key == Key.Backspace || e.key == Key.Escape) && code.isNotEmpty() -> { deleteLast(); true }
                    else -> false
                }
            },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // Explicit colour: the rest of the TV UI never relies on the default content colour
            Text("IPTV Center TV", style = MaterialTheme.typography.headlineSmall, color = Color.White)
            Spacer(Modifier.height(16.dp))

            if (!advanced) {
                // ---- 配对码模式：6 格码位（焦点锚点，数字键/键盘共用）----
                Box(
                    modifier = Modifier
                        .focusRequester(codeFocus)
                        .focusable(),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (i in 0 until 6) {
                            CodeDigitBox(digit = code.getOrNull(i), current = i == code.length)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "数字键输入手机「设置 › 电视配对」生成的 6 位配对码，输完自动配对",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                )
                Spacer(Modifier.height(14.dp))

                // ---- 服务器地址：只读行 + 修改入口（免 D-pad 重输 URL）----
                if (editingServer) {
                    OutlinedTextField(
                        value = server,
                        onValueChange = { server = it },
                        label = { Text("服务器地址") },
                        placeholder = { Text("http://10.0.0.249:8888") },
                        singleLine = true,
                        modifier = Modifier
                            .widthIn(max = 480.dp)
                            .fillMaxWidth()
                            .focusRequester(serverFocus)
                            .onFocusChanged { serverFieldFocused = it.isFocused }
                            // 单行 TextField 吞掉上下方向键（光标移动），TV 端焦点会困死在框内：
                            // 方向键一律当"输完了"，焦点让给码位区
                            .onPreviewKeyEvent { e ->
                                if (e.type == KeyEventType.KeyUp &&
                                    (e.key == Key.DirectionDown || e.key == Key.DirectionUp)
                                ) { codeFocus.requestFocus(); true } else false
                            },
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            server,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        )
                        Spacer(Modifier.width(12.dp))
                        TextButton(onClick = { editingServer = true }) { Text("修改") }
                    }
                }
                Spacer(Modifier.height(16.dp))

                // ---- 紧凑屏幕键盘（无数字键遥控器兜底；点击与物理键同路径）----
                val keys = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("清空", "0", "⌫"),
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    keys.forEach { rowKeys ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowKeys.forEach { k ->
                                Surface(
                                    onClick = {
                                        when (k) {
                                            "⌫" -> deleteLast()
                                            "清空" -> if (!busy) code = ""
                                            else -> appendDigit(k[0])
                                        }
                                    },
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.size(width = 72.dp, height = 40.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(k, style = MaterialTheme.typography.titleSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // ---- 高级模式：地址 + 完整令牌 ----
                val tokenFocus = remember { FocusRequester() }
                val connectFocus = remember { FocusRequester() }
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it },
                    label = { Text("服务器地址") },
                    placeholder = { Text("http://192.168.1.10:8888") },
                    singleLine = true,
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .focusRequester(serverFocus)
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyUp && e.key == Key.DirectionDown) {
                                tokenFocus.requestFocus(); true
                            } else false
                        },
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("设备令牌") },
                    placeholder = { Text("iptv-xxxxxxxx") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .focusRequester(tokenFocus)
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyUp) false else when (e.key) {
                                Key.DirectionDown -> { connectFocus.requestFocus(); true }
                                Key.DirectionUp -> { serverFocus.requestFocus(); true }
                                else -> false
                            }
                        },
                )
                Spacer(Modifier.height(20.dp))

                if (busy) {
                    CircularProgressIndicator()
                } else {
                    Button(
                        onClick = {
                            if (server.isBlank() || token.isBlank()) {
                                message = "请填写服务器地址和令牌"
                                return@Button
                            }
                            busy = true
                            message = null
                            vm.testConnection(server, token) { result ->
                                result
                                    .onSuccess {
                                        message = "连接成功，正在进入…"
                                        vm.saveAndEnter(server, token) { ok ->
                                            busy = false
                                            if (ok) onLoggedIn() else message = "未获取到频道"
                                        }
                                    }
                                    .onFailure {
                                        busy = false
                                        message = "连接失败：${it.message}"
                                    }
                            }
                        },
                        modifier = Modifier
                            .widthIn(max = 480.dp)
                            .fillMaxWidth()
                            .focusRequester(connectFocus),
                    ) { Text("连接并进入") }
                }
            }

            Spacer(Modifier.height(10.dp))
            // 固定高度状态槽：busy/错误信息共用，不出现时也占位——
            // 消息出现前后布局零位移，底部按钮不会被顶出屏（真 TV 高度预算 ~540dp）
            Box(Modifier.height(22.dp), contentAlignment = Alignment.Center) {
                when {
                    busy && !advanced -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在配对…", style = MaterialTheme.typography.bodySmall, color = Color.White)
                    }
                    message != null -> Text(
                        message ?: "",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            // 高度预算紧：切换按钮压到 32dp（默认 40dp 会挤占状态槽余量）
            OutlinedButton(
                onClick = { advanced = !advanced; message = null },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Text(if (advanced) "返回配对码登录" else "手动输入令牌（高级）", style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    // 初始焦点：已有地址→码位（直接开输）；无地址→地址输入框
    LaunchedEffect(Unit) {
        if (editingServer) serverFocus.requestFocus() else codeFocus.requestFocus()
    }
}

/** 单个码位：已输数字描主题色边框，当前待输位显示游标条，布局固定无跳变。 */
@Composable
private fun CodeDigitBox(digit: Char?, current: Boolean) {
    val borderColor = when {
        digit != null -> MaterialTheme.colorScheme.primary
        current -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(width = 48.dp, height = 54.dp)
            .border(1.5.dp, borderColor, MaterialTheme.shapes.medium),
    ) {
        if (digit != null) {
            Text(
                digit.toString(),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        } else if (current) {
            // 当前输入位游标
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(30.dp)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)),
            )
        }
    }
}
