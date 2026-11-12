package io.github.septrum101.iptv.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.septrum101.iptv.app.AppViewModel
import kotlinx.coroutines.launch
import io.github.septrum101.iptv.core.Channel

private const val TAB_FAVORITES = "收藏"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelListScreen(vm: AppViewModel, onPlayChannel: (Channel) -> Unit) {
    val channels by vm.channels.collectAsState()
    val categories by vm.categories.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    var tab by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    val tabs = remember(categories) { listOf(TAB_FAVORITES) + categories }
    // 默认落在第一个真实分类上，避免收藏为空时白屏。
    val activeTab = tab ?: categories.firstOrNull() ?: TAB_FAVORITES

    val shown = remember(channels, activeTab, search) {
        when {
            search.isNotBlank() -> channels.filter { it.name.contains(search, true) }
            activeTab == TAB_FAVORITES -> channels.filter { it.favorite }
            else -> channels.filter { it.category == activeTab }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("频道") },
            actions = {
                if (loading) {
                    CircularProgressIndicator(Modifier.padding(end = 16.dp).width(22.dp))
                }
                IconButton(onClick = { scope.launch { vm.refreshAll() } }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                }
            },
        )

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("搜索频道") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )

        ScrollableTabRow(selectedTabIndex = tabs.indexOf(activeTab).coerceAtLeast(0), edgePadding = 16.dp) {
            tabs.forEach { name ->
                Tab(
                    selected = activeTab == name && search.isBlank(),
                    onClick = {
                        search = ""
                        tab = name
                    },
                    text = { Text(name) },
                )
            }
        }

        error?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp),
            )
        }

        if (shown.isEmpty()) {
            Text(
                if (activeTab == TAB_FAVORITES) "还没有收藏，点右侧星标收藏喜欢的频道" else "该分类暂无频道",
                modifier = Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.outline,
            )
        }

        LazyColumn(state = rememberLazyListState(), modifier = Modifier.fillMaxSize()) {
            items(shown, key = { it.uuid }) { ch ->
                ChannelRow(
                    channel = ch,
                    onClick = { onPlayChannel(ch) },
                    onToggleFavorite = { vm.toggleFavorite(ch) },
                )
            }
        }
    }
}

@Composable
private fun ChannelRow(channel: Channel, onClick: () -> Unit, onToggleFavorite: () -> Unit) {
    Surface(tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                channel.num.ifBlank { "—" },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(40.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(channel.name, style = MaterialTheme.typography.bodyLarge)
                val res = channel.resolutions.joinToString("/") { it.name }
                if (res.isNotBlank()) {
                    Text(res, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                }
            }
            if (channel.hd) {
                Text("HD", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.width(8.dp))
            }
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    if (channel.favorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = "收藏",
                    tint = if (channel.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}
