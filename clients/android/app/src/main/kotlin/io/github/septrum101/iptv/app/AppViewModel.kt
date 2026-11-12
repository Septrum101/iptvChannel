package io.github.septrum101.iptv.app

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.septrum101.iptv.core.Channel
import io.github.septrum101.iptv.core.EpgResp
import io.github.septrum101.iptv.core.IptvRepository
import io.github.septrum101.iptv.core.Program
import io.github.septrum101.iptv.core.Settings
import io.github.septrum101.iptv.core.SettingsStore
import io.github.septrum101.iptv.core.StatusResp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val store = SettingsStore(app)
    val repo = IptvRepository()

    val settings = mutableStateOf(Settings("", ""))

    private val _channels = MutableStateFlow<List<Channel>>(emptyList())
    val channels: StateFlow<List<Channel>> = _channels

    private val _categories = MutableStateFlow<List<String>>(emptyList())
    val categories: StateFlow<List<String>> = _categories

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _epg = MutableStateFlow<EpgResp?>(null)
    val epg: StateFlow<EpgResp?> = _epg

    // playback state
    val currentChannel = mutableStateOf<Channel?>(null)
    val playUrl = mutableStateOf<String?>(null)
    val isLive = mutableStateOf(true)

    /** Restore persisted credentials, configure the repo, preload channels. */
    fun bootstrap() {
        viewModelScope.launch {
            store.flow.collect { s ->
                settings.value = s
                if (s.configured) repo.configure(s.serverUrl, s.token)
            }
        }
        viewModelScope.launch {
            val s = store.current()
            if (s.configured) {
                repo.configure(s.serverUrl, s.token)
                refreshAll()
            }
        }
    }

    fun testConnection(serverUrl: String, token: String, onResult: (Result<StatusResp>) -> Unit) {
        viewModelScope.launch { onResult(repo.testConnection(serverUrl, token)) }
    }

    fun saveAndEnter(serverUrl: String, token: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            store.save(serverUrl, token)
            repo.configure(serverUrl, token)
            refreshAll()
            onDone(_channels.value.isNotEmpty())
        }
    }

    suspend fun refreshAll() {
        _loading.value = true
        _error.value = null
        repo.categories()
            .onSuccess { _categories.value = it.map { c -> c.name } }
            .onFailure { _error.value = it.message }
        repo.channels()
            .onSuccess { _channels.value = it }
            .onFailure { _error.value = it.message }
        repo.refreshFavorites()
        _loading.value = false
    }

    fun loadEpg(uuid: String, date: String? = null) {
        viewModelScope.launch {
            repo.epg(uuid, date)
                .onSuccess { _epg.value = it }
                .onFailure { _epg.value = EpgResp(date ?: "", emptyList()) }
        }
    }

    /** Prepare live playback of a channel. */
    fun play(channel: Channel) {
        currentChannel.value = channel
        playUrl.value = null
        viewModelScope.launch {
            repo.playUrl(channel.uuid)
                .onSuccess { (name, url) ->
                    isLive.value = true
                    playUrl.value = url
                }
                .onFailure { _error.value = "获取播放地址失败: ${it.message}" }
        }
    }

    /** Play a catchup program URL (HLS via server proxy). */
    fun playCatchup(url: String) {
        isLive.value = false
        playUrl.value = url
    }

    fun backToLive() {
        currentChannel.value?.let { play(it) }
    }

    fun toggleFavorite(channel: Channel) {
        viewModelScope.launch {
            if (repo.toggleFavorite(channel)) {
                // refresh the favorite flags in place
                _channels.value = _channels.value.map {
                    if (it.uuid == channel.uuid) it.copy(favorite = it.uuid in repo.favoriteUuids) else it
                }
            }
        }
    }
}
