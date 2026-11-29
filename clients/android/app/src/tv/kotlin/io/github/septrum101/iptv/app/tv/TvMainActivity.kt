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

/**
 * TV entry point (LEANBACK_LAUNCHER). It shares AppViewModel/:core and the player UI with the
 * phone build; only the interaction layer differs (D-pad, see TvPlayerScreen).
 * A paired TV goes straight to the player on a cold start and resumes the last channel (the
 * same boot flow as the phone); channels are picked through the channel panel alone, there is
 * no separate channel wall (in line with the phone's "the player is the home screen").
 */
class TvMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvTheme {
                val vm: AppViewModel = viewModel()
                val settings by vm.settings

                LaunchedEffect(Unit) { vm.bootstrap() }

                if (!vm.ready.value) {
                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF000000)))
                } else {
                    var inPlayer by remember {
                        mutableStateOf(settings.configured) // unpaired goes to the login page first and on to the player once paired
                    }
                    when {
                        !inPlayer ->
                            TvLoginScreen(vm) { inPlayer = true }
                        else -> {
                            // Cold start: once the channel list is ready, resume the last channel (or the first one) and go straight to the player
                            val channelsState by vm.channels.collectAsState()
                            LaunchedEffect(channelsState) {
                                if (channelsState.isNotEmpty() && vm.currentChannel.value == null) {
                                    val target = vm.bootChannel.value
                                        ?.takeIf { l -> channelsState.any { it.uuid == l } }
                                        ?: channelsState.first().uuid
                                    channelsState.firstOrNull { it.uuid == target }?.let { vm.play(it) }
                                }
                            }
                            TvPlayerScreen(vm, onLogout = { inPlayer = false })
                        }
                    }
                }
            }
        }
    }
}
