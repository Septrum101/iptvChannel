package io.github.septrum101.iptv.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.SystemBarStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.septrum101.iptv.app.ui.IptvTheme
import io.github.septrum101.iptv.app.ui.LoginScreen
import io.github.septrum101.iptv.app.ui.MainScreen
import io.github.septrum101.iptv.app.ui.PlayerScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb()),
        )
        setContent {
            IptvTheme {
                val nav = rememberNavController()
                val vm: AppViewModel = viewModel()
                val settings by vm.settings

                LaunchedEffect(Unit) { vm.bootstrap() }

                if (!vm.ready.value) {
                    // 配置加载中：纯色占位，避免登录页对已配置用户闪现
                    Box(
                        modifier = androidx.compose.ui.Modifier
                            .fillMaxSize()
                            .background(Color(0xFF101014)),
                    )
                } else {

                // 已配置用户直达播放器（恢复上次频道），未配置先登录。
                val start = if (settings.configured) "boot" else "login"
                NavHost(navController = nav, startDestination = start) {
                    composable("login") {
                        LoginScreen(vm = vm) {
                            nav.navigate("boot") { popUpTo("login") { inclusive = true } }
                        }
                    }
                    composable("boot") {
                        // 等频道列表就绪后跳播放器：上次观看的频道，否则第一个频道
                        val channelsState = vm.channels.collectAsState().value
                        LaunchedEffect(channelsState) {
                            if (channelsState.isNotEmpty()) {
                                val target = vm.bootChannel.value
                                    ?.takeIf { l -> channelsState.any { it.uuid == l } }
                                    ?: channelsState.first().uuid
                                nav.navigate("player/$target") { popUpTo("boot") { inclusive = true } }
                            }
                        }
                        Box(modifier = androidx.compose.ui.Modifier.fillMaxSize().background(Color(0xFF101014)))
                    }
                    composable("channels") {
                        MainScreen(vm = vm) { ch ->
                            nav.navigate("player/${ch.uuid}")
                        }
                    }
                    composable("player/{uuid}") { entry ->
                        val activity = LocalContext.current as? android.app.Activity
                        PlayerScreen(
                            vm = vm,
                            uuid = entry.arguments?.getString("uuid") ?: "",
                            onExit = {
                                // 播放器即主页：返回箭头退到后台（保进程，下次秒开）
                                activity?.moveTaskToBack(true)
                            },
                        )
                    }
                }
                }
            }
        }
    }
}
