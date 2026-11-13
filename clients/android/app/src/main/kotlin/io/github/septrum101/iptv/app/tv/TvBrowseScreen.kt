package io.github.septrum101.iptv.app.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.septrum101.iptv.app.AppViewModel
import io.github.septrum101.iptv.core.Channel

/** TV channel wall with category row + D-pad friendly grid. */
@Composable
fun TvBrowseScreen(vm: AppViewModel, onPlay: () -> Unit) {
    val channels by vm.channels.collectAsState()
    val categories by vm.categories.collectAsState()
    val loading by vm.loading.collectAsState()
    val nowMap by vm.nowMap.collectAsState()
    var category by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { if (channels.isEmpty()) vm.refreshAll() }

    val shown = remember(channels, category) {
        category?.let { c -> channels.filter { it.category == c } } ?: channels
    }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        Text("频道", style = MaterialTheme.typography.headlineSmall)
        if (loading) Text("加载中…", color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(12.dp))

        // Category filter row (D-pad focusable chips).
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvChip("全部", category == null) { category = null }
            categories.forEach { c ->
                TvChip(c, category == c) { category = c }
            }
        }
        Spacer(Modifier.height(16.dp))

        LazyVerticalGrid(
            columns = GridCells.Fixed(5),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(shown, key = { it.uuid }) { ch ->
                TvChannelCard(ch, nowMap[ch.uuid]?.name) {
                    vm.play(ch)
                    onPlay()
                }
            }
        }
    }
}

@Composable
private fun TvChip(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
            else MaterialTheme.colorScheme.surfaceVariant,
        ),
        border = if (focused) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.onFocusChanged { focused = it.isFocused },
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            color = if (selected) MaterialTheme.colorScheme.primary else Color.White,
        )
    }
}

@Composable
private fun TvChannelCard(channel: Channel, now: String?, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = if (focused) MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
            else MaterialTheme.colorScheme.surface,
        ),
        border = if (focused) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .height(84.dp)
            .onFocusChanged { focused = it.isFocused }
            .focusable(),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                channel.num.ifBlank { "" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                channel.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
            )
            Column {
                now?.let {
                    Text("正在播 · $it", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f), maxLines = 1)
                }
                if (channel.favorite) {
                    Text("★ 收藏", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
