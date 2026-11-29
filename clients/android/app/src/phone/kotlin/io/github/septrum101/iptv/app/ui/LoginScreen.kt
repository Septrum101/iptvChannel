package io.github.septrum101.iptv.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.septrum101.iptv.app.AppViewModel
import io.github.septrum101.iptv.core.Settings

@Composable
fun LoginScreen(vm: AppViewModel, onLoggedIn: () -> Unit) {
    val initial by vm.settings
    var server by remember(initial.serverUrl) { mutableStateOf(initial.serverUrl) }
    var token by remember(initial.token) { mutableStateOf(initial.token) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        // Explicit colour: outside a Surface the default content colour is black, i.e. invisible
        // on the dark window background
        Text("IPTV Center", style = MaterialTheme.typography.headlineMedium, color = Color.White)
        Spacer(Modifier.height(32.dp))

        OutlinedTextField(
            value = server,
            onValueChange = { server = it },
            label = { Text("服务器地址") },
            placeholder = { Text("http://192.168.1.10:8888") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("设备令牌") },
            placeholder = { Text("iptv-xxxxxxxx") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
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
                                message = "连接成功（服务端 ${it.version}），正在进入…"
                                vm.saveAndEnter(server, token) { ok ->
                                    busy = false
                                    if (ok) onLoggedIn() else message = "进入失败：未获取到频道"
                                }
                            }
                            .onFailure {
                                busy = false
                                message = "连接失败：${it.message}"
                            }
                    }
                },
                modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
            ) { Text("连接并进入") }
        }

        message?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
