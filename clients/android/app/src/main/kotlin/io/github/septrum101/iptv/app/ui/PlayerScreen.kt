package io.github.septrum101.iptv.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import io.github.septrum101.iptv.app.AppViewModel
import io.github.septrum101.iptv.core.PlayerFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(vm: AppViewModel, uuid: String) {
    val url by vm.playUrl
    val channel by vm.currentChannel
    val epg by vm.epg.collectAsState()
    val error by vm.error.collectAsState()
    var showEpg by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }

    LaunchedEffect(uuid) {
        val ch = vm.channels.value.firstOrNull { it.uuid == uuid }
        if (ch != null && vm.currentChannel.value?.uuid != uuid) {
            vm.play(ch)
        }
        vm.loadEpg(uuid)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player?.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { player?.play() }
    DisposableEffect(Unit) {
        onDispose {
            player?.release()
            player = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text(channel?.name ?: "正在加载…")
                    if (!vm.isLive.value) {
                        Text(
                            "回看中 · 点击左上角返回直播",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = { vm.backToLive() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回直播")
                }
            },
            actions = {
                IconButton(onClick = { showEpg = !showEpg }) {
                    Icon(Icons.Filled.Schedule, contentDescription = "节目单")
                }
            },
        )

        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        }

        Spacer(Modifier.height(8.dp))
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .padding(horizontal = 8.dp),
            factory = { ctx ->
                PlayerView(ctx).apply { useController = true }
            },
            update = { view ->
                val u = url ?: return@AndroidView
                val existing = player
                when {
                    existing == null -> {
                        val p = PlayerFactory.create(view.context, u, vm.isLive.value)
                        player = p
                        view.player = p
                    }
                    existing.currentMediaItem?.localConfiguration?.uri?.toString() != u -> {
                        PlayerFactory.switchTo(existing, u, vm.isLive.value)
                    }
                }
            },
        )
    }

    if (showEpg) {
        ModalBottomSheet(onDismissRequest = { showEpg = false }) {
            Text(
                "节目单 · ${channel?.name ?: ""}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val programs = epg?.programs ?: emptyList()
            if (programs.isEmpty()) {
                Text("暂无节目单", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.outline)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(420.dp),
                ) {
                    items(programs, key = { "${it.start}-${it.name}" }) { p ->
                        val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = p.catchupUrl != null) {
                                    p.catchupUrl?.let {
                                        vm.playCatchup(it)
                                        showEpg = false
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(
                                fmt.format(Date(p.start * 1000)),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(52.dp),
                            )
                            Text(p.name, modifier = Modifier.weight(1f))
                            if (p.catchupUrl != null) {
                                Text("回看", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
