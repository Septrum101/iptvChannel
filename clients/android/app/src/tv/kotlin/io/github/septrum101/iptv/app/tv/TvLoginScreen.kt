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

/**
 * TV login page: pairing-code mode (typed with the remote's digit keys, redeemed automatically
 * once all 6 digits are in) and an advanced mode that takes the address + token by hand.
 */
@Composable
fun TvLoginScreen(vm: AppViewModel, onLoggedIn: () -> Unit) {
    val initial by vm.settings
    var advanced by remember { mutableStateOf(false) }
    var server by remember(initial.serverUrl) { mutableStateOf(initial.serverUrl) }
    var code by remember { mutableStateOf("") }
    var token by remember(initial.token) { mutableStateOf(initial.token) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Address editing state: a saved address is a read-only row by default ("Edit" switches to the
    // field); with no address the field shows straight away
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
                // A failure clears the code for re-entry: with auto-submit, retrying just means typing the 6 digits again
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

    // BACK: advanced mode -> back to the code; address field focused (IME already closed) ->
    // focus goes to the digits; code not empty -> delete the last digit; otherwise the system handles it
    BackHandler(enabled = advanced || code.isNotEmpty() || serverFieldFocused) {
        when {
            advanced -> advanced = false
            serverFieldFocused -> codeFocus.requestFocus()
            else -> deleteLast()
        }
    }

    // Key routing hangs on the outermost node (same pattern as TvPlayerScreen). While the address
    // field has focus, digits and Backspace are let through to it; under any other focus the digit
    // keys type the pairing code.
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
                // ---- Pairing-code mode: 6 digit slots (the focus anchor; shared by digit keys and keyboard) ----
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

                // ---- Server address: read-only row + an edit entry (saves retyping the URL on a D-pad) ----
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
                            // A single-line TextField swallows the up/down direction keys (cursor movement) and TV focus
                            // would be trapped inside it: any direction key counts as "done typing" and focus goes to the
                            // digit area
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

                // ---- Compact on-screen keyboard (a fallback for remotes without digit keys; taps take the same path as physical keys) ----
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
                // ---- Advanced mode: address + full token ----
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
            // Fixed-height status slot: shared by busy / error messages and reserved even when empty, so
            // the layout does not move when a message appears and the bottom buttons are not pushed off
            // screen (a real TV has about 540dp of height to spend)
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
            // Height is tight: the toggle button is squeezed to 32dp (the default 40dp would eat into the
            // status slot's margin)
            OutlinedButton(
                onClick = { advanced = !advanced; message = null },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Text(if (advanced) "返回配对码登录" else "手动输入令牌（高级）", style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    // Initial focus: with an address, the digit slots (typing can start at once); without one, the address field
    LaunchedEffect(Unit) {
        if (editingServer) serverFocus.requestFocus() else codeFocus.requestFocus()
    }
}

/**
 * One digit slot: an entered digit gets a primary-coloured outline and the slot awaiting input
 * shows a cursor bar; the layout is fixed and never jumps.
 */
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
            // Cursor of the slot being typed
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(30.dp)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)),
            )
        }
    }
}
