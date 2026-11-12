package io.github.septrum101.iptv.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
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

                // 已有有效配置时跳过登录页。
                val start = if (settings.configured) "channels" else "login"
                NavHost(navController = nav, startDestination = start) {
                    composable("login") {
                        LoginScreen(vm = vm) {
                            nav.navigate("channels") { popUpTo("login") { inclusive = true } }
                        }
                    }
                    composable("channels") {
                        MainScreen(vm = vm) { ch ->
                            nav.navigate("player/${ch.uuid}")
                        }
                    }
                    composable("player/{uuid}") { entry ->
                        PlayerScreen(
                            vm = vm,
                            uuid = entry.arguments?.getString("uuid") ?: "",
                            onExit = { nav.popBackStack() },
                        )
                    }
                }
            }
        }
    }
}
