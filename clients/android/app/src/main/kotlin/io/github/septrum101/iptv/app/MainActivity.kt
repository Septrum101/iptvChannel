package io.github.septrum101.iptv.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.septrum101.iptv.app.ui.ChannelListScreen
import io.github.septrum101.iptv.app.ui.LoginScreen
import io.github.septrum101.iptv.app.ui.PlayerScreen
import io.github.septrum101.iptv.app.ui.IptvTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            IptvTheme {
                val nav = rememberNavController()
                val vm: AppViewModel = viewModel()
                val settings by vm.settings

                LaunchedEffect(Unit) { vm.bootstrap() }

                // 已有有效配置时跳过登录页。
                val start = if (settings.configured) "channels" else "login"
                NavHost(navController = nav, startDestination = start) {
                    composable("login") {
                        LoginScreen(vm = vm) {
                            nav.navigate("channels") { popUpTo("login") { inclusive = true } }
                        }
                    }
                    composable("channels") {
                        ChannelListScreen(
                            vm = vm,
                            onPlayChannel = { nav.navigate("player/${it.uuid}") },
                        )
                    }
                    composable("player/{uuid}") { entry ->
                        PlayerScreen(vm = vm, uuid = entry.arguments?.getString("uuid") ?: "")
                    }
                }
            }
        }
    }
}
