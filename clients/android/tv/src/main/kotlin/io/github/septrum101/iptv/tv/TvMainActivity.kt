package io.github.septrum101.iptv.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.septrum101.iptv.tv.ui.TvLoginScreen
import io.github.septrum101.iptv.tv.ui.TvBrowseScreen
import io.github.septrum101.iptv.tv.ui.TvPlayerScreen
import io.github.septrum101.iptv.tv.ui.TvTheme

class TvMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvTheme {
                val vm: TvViewModel = viewModel()
                var screen by remember { mutableStateOf<TvScreen>(TvScreen.Login) }

                LaunchedEffect(Unit) { vm.bootstrap() }

                when (val s = screen) {
                    is TvScreen.Login ->
                        TvLoginScreen(vm) { screen = TvScreen.Browse }
                    is TvScreen.Browse ->
                        TvBrowseScreen(vm) { screen = TvScreen.Player }
                    is TvScreen.Player ->
                        TvPlayerScreen(vm) { screen = TvScreen.Browse }
                }
            }
        }
    }
}

sealed interface TvScreen {
    data object Login : TvScreen
    data object Browse : TvScreen
    data object Player : TvScreen
}
