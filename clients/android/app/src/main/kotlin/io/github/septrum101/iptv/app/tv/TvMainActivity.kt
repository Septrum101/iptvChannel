package io.github.septrum101.iptv.app.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.septrum101.iptv.app.AppViewModel
import io.github.septrum101.iptv.app.ui.IptvTheme

/**
 * TV 入口（LEANBACK_LAUNCHER）。与手机端共用 AppViewModel 与 :core 数据层，
 * 仅 UI 树不同：登录(配对码) → 频道墙 → 播放器。
 * 已配对的电视冷启动直进播放器并恢复上次频道（与手机端 boot 流程一致）。
 */
class TvMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            IptvTheme {
                val vm: AppViewModel = viewModel()
                val settings by vm.settings

                LaunchedEffect(Unit) { vm.bootstrap() }

                if (!vm.ready.value) {
                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF000000)))
                } else {
                    var screen by remember {
                        mutableStateOf(if (settings.configured) TvScreen.Boot else TvScreen.Login)
                    }
                    when (screen) {
                        TvScreen.Login ->
                            TvLoginScreen(vm) { screen = TvScreen.Browse }
                        TvScreen.Boot -> {
                            // 冷启动：等频道列表就绪后恢复上次频道（否则第一个），直进播放器
                            val channelsState by vm.channels.collectAsState()
                            LaunchedEffect(channelsState) {
                                if (channelsState.isNotEmpty() && screen == TvScreen.Boot) {
                                    val target = vm.bootChannel.value
                                        ?.takeIf { l -> channelsState.any { it.uuid == l } }
                                        ?: channelsState.first().uuid
                                    channelsState.firstOrNull { it.uuid == target }?.let { vm.play(it) }
                                    screen = TvScreen.Player
                                }
                            }
                            Box(modifier = Modifier.fillMaxSize().background(Color(0xFF000000)))
                        }
                        TvScreen.Browse ->
                            TvBrowseScreen(vm) { screen = TvScreen.Player }
                        TvScreen.Player ->
                            TvPlayerScreen(vm) { screen = TvScreen.Browse }
                    }
                }
            }
        }
    }
}

private sealed interface TvScreen {
    data object Login : TvScreen
    data object Boot : TvScreen
    data object Browse : TvScreen
    data object Player : TvScreen
}
