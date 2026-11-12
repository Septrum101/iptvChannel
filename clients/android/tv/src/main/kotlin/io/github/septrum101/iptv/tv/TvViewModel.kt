package io.github.septrum101.iptv.tv

import android.app.Application
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.septrum101.iptv.core.Channel
import io.github.septrum101.iptv.core.EpgResp
import io.github.septrum101.iptv.core.IptvRepository
import io.github.septrum101.iptv.core.Program
import io.github.septrum101.iptv.core.NowProgram
import io.github.septrum101.iptv.core.Settings
import io.github.septrum101.iptv.core.SettingsStore
import io.github.septrum101.iptv.core.StatusResp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class TvViewModel(app: Application) : AndroidViewModel(app) {

    private val store = SettingsStore(app)
    val repo = IptvRepository()

    val settings = mutableStateOf(Settings("", ""))

    private val _channels = MutableStateFlow<List<Channel>>(emptyList())
    val channels: StateFlow<List<Channel>> = _channels

    private val _categories = MutableStateFlow<List<String>>(emptyList())
    val categories: StateFlow<List<String>> = _categories

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val _epg = MutableStateFlow<EpgResp?>(null)
    val epg: StateFlow<EpgResp?> = _epg

    private val _nowMap = MutableStateFlow<Map<String, NowProgram>>(emptyMap())
    val nowMap: StateFlow<Map<String, NowProgram>> = _nowMap

    val currentChannel = mutableStateOf<Channel?>(null)
    val playUrl = mutableStateOf<String?>(null)
    val isLive = mutableStateOf(true)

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

    /** 用 6 位配对码登录：兑换出完整令牌与规范化服务器地址后保存进入。 */
    fun redeemLogin(serverUrl: String, code: String, onDone: (ok: Boolean, message: String?) -> Unit) {
        viewModelScope.launch {
            repo.redeem(serverUrl, code)
                .onSuccess { resp ->
                    saveAndEnter(resp.serverUrl, resp.token) { ok ->
                        onDone(ok, if (ok) null else "连接成功但未获取到频道")
                    }
                }
                .onFailure { onDone(false, "配对码无效或已过期：${it.message}") }
        }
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
        _message.value = null
        repo.categories().onSuccess { _categories.value = it.map { c -> c.name } }
        repo.channels()
            .onSuccess { _channels.value = it }
            .onFailure { _message.value = it.message }
        repo.refreshFavorites()
        repo.now().onSuccess { _nowMap.value = it }
        _loading.value = false
    }

    fun play(channel: Channel) {
        currentChannel.value = channel
        playUrl.value = null
        viewModelScope.launch {
            repo.playUrl(channel.uuid)
                .onSuccess { (_, url) ->
                    isLive.value = true
                    playUrl.value = url
                }
                .onFailure { _message.value = "获取播放地址失败: ${it.message}" }
        }
    }

    fun playCatchup(url: String) {
        isLive.value = false
        playUrl.value = url
    }

    fun backToLive() {
        currentChannel.value?.let { play(it) }
    }

    fun loadEpg(uuid: String, date: String? = null) {
        viewModelScope.launch {
            repo.epg(uuid, date).onSuccess { _epg.value = it }
        }
    }

    /** Number-key zapping: find by channel num, fallback to index. */
    fun channelByNumber(num: String): Channel? =
        _channels.value.firstOrNull { it.num == num }
}

// Context helper for DataStore in core (unused placeholder to keep imports tidy).
internal val Context.settingsStore: SettingsStore
    get() = SettingsStore(this)
