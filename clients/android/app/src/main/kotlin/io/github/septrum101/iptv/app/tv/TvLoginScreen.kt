package io.github.septrum101.iptv.app.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.septrum101.iptv.app.AppViewModel

/** TV 登录页：默认 6 位配对码（遥控器数字键输入），高级模式手输地址+令牌。 */
@Composable
fun TvLoginScreen(vm: AppViewModel, onLoggedIn: () -> Unit) {
    val initial by vm.settings
    var advanced by remember { mutableStateOf(false) }
    var server by remember(initial.serverUrl) { mutableStateOf(initial.serverUrl) }
    var code by remember { mutableStateOf("") }
    var token by remember(initial.token) { mutableStateOf(initial.token) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val serverFocus = remember { FocusRequester() }

    Column(
        modifier = Modifier.fillMaxSize().padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("IPTV Center TV", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(28.dp))

        if (!advanced) {
            // ---- 配对码模式：服务器地址 + 6 位数字码 ----
            OutlinedTextField(
                value = server,
                onValueChange = { server = it },
                label = { Text("服务器地址（仅首次输入）") },
                placeholder = { Text("http://10.0.0.249:8888") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).focusRequester(serverFocus),
            )
            Spacer(Modifier.height(20.dp))

            Text(
                if (code.isEmpty()) "输入手机上生成的配对码" else code.chunked(3).joinToString(" "),
                style = if (code.isEmpty()) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.headlineMedium,
                color = if (code.isEmpty()) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f) else MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(16.dp))

            // 遥控器数字键盘
            val keys = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("清空", "0", "⌫"),
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                keys.forEach { rowKeys ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowKeys.forEach { k ->
                            Surface(
                                onClick = {
                                    when (k) {
                                        "⌫" -> if (code.isNotEmpty()) code = code.dropLast(1)
                                        "清空" -> code = ""
                                        else -> if (code.length < 6) code += k
                                    }
                                },
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(width = 96.dp, height = 52.dp),
                            ) {
                                Text(
                                    k,
                                    style = MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))

            if (busy) {
                CircularProgressIndicator()
            } else {
                Button(
                    onClick = {
                        if (server.isBlank()) {
                            message = "请填写服务器地址"
                            return@Button
                        }
                        if (code.length != 6) {
                            message = "请输入 6 位配对码"
                            return@Button
                        }
                        busy = true
                        message = null
                        vm.redeemLogin(server, code) { ok, msg ->
                            busy = false
                            if (ok) onLoggedIn() else message = msg
                        }
                    },
                    modifier = Modifier.fillMaxWidth().widthIn(max = 320.dp).focusable(),
                    enabled = code.length == 6,
                ) { Text("配对并进入") }
            }

            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { advanced = true }) { Text("手动输入令牌（高级）") }
        } else {
            // ---- 高级模式：地址 + 完整令牌 ----
            OutlinedTextField(
                value = server,
                onValueChange = { server = it },
                label = { Text("服务器地址") },
                placeholder = { Text("http://192.168.1.10:8888") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp).focusRequester(serverFocus),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("设备令牌") },
                placeholder = { Text("iptv-xxxxxxxx") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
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
                    modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp).focusable(),
                ) { Text("连接并进入") }
            }

            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { advanced = false }) { Text("返回配对码登录") }
        }

        message?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, color = MaterialTheme.colorScheme.primary)
        }
    }
}
