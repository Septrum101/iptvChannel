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
                    // Settings still loading: a plain placeholder, so paired users never see the login page flash
                    Box(
                        modifier = androidx.compose.ui.Modifier
                            .fillMaxSize()
                            .background(Color(0xFF101014)),
                    )
                } else {

                // Paired users go straight to the player (resuming the last channel); unpaired ones log in first.
                val start = if (settings.configured) "boot" else "login"
                NavHost(navController = nav, startDestination = start) {
                    composable("login") {
                        LoginScreen(vm = vm) {
                            nav.navigate("boot") { popUpTo("login") { inclusive = true } }
                        }
                    }
                    composable("boot") {
                        // Once the channel list is ready, go to the player: the channel watched last, otherwise the first one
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
                    composable("player/{uuid}") { entry ->
                        val activity = LocalContext.current as? android.app.Activity
                        PlayerScreen(
                            vm = vm,
                            uuid = entry.arguments?.getString("uuid") ?: "",
                            onExit = {
                                // The player is the home screen: the back arrow moves the app to the background (keeps the process, so it reopens instantly)
                                activity?.moveTaskToBack(true)
                            },
                            onLogout = {
                                nav.navigate("login") { popUpTo(0) { inclusive = true } }
                            },
                        )
                    }
                }
                }
            }
        }
    }
}
