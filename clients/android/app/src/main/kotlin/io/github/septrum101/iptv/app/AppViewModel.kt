package io.github.septrum101.iptv.app

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.septrum101.iptv.core.Channel
import io.github.septrum101.iptv.core.EpgResp
import io.github.septrum101.iptv.core.IptvRepository
import io.github.septrum101.iptv.core.NowProgram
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
    /** 配置是否已从磁盘加载完成（避免已配置用户看到登录页闪现）。 */
    val ready = mutableStateOf(false)

    /** 上次观看的频道（启动直进播放器用）。 */
    val bootChannel = mutableStateOf<String?>(null)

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

    private val _nowMap = MutableStateFlow<Map<String, NowProgram>>(emptyMap())
    val nowMap: StateFlow<Map<String, NowProgram>> = _nowMap

    // playback state
    val currentChannel = mutableStateOf<Channel?>(null)
    val playUrl = mutableStateOf<String?>(null)
    val isLive = mutableStateOf(true)
    val epgDate = mutableStateOf<String?>(null) // null = 今天
    /** 当前 _epg 属于哪个频道（换台后等待新数据时的归属校验） */
    val epgChannel = mutableStateOf<String?>(null)

    /** 当前列表顺序的播放队列，用于播放页上/下一个换台 */
    val playQueue = mutableStateOf<List<Channel>>(emptyList())

    /** Restore persisted credentials, configure the repo, preload channels. */
    fun bootstrap() {
        viewModelScope.launch {
            val s = store.current()
            settings.value = s
            bootChannel.value = store.lastChannel()
            ready.value = true
            if (s.configured) repo.configure(s.serverUrl, s.token)
            store.flow.collect { st ->
                settings.value = st
                if (st.configured) repo.configure(st.serverUrl, st.token)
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

    /** 保存连接配置（服务器/令牌）；flow 会自动回推 settings，repo 随之重配。 */
    fun saveConnection(serverUrl: String, token: String) {
        viewModelScope.launch { store.save(serverUrl, token) }
    }

    /** 保存播放器显示开关（时钟/电量）。 */
    fun saveDisplay(showClock: Boolean, showBattery: Boolean) {
        viewModelScope.launch { store.saveDisplay(showClock, showBattery) }
    }

    fun testConnection(serverUrl: String, token: String, onResult: (Result<StatusResp>) -> Unit) {
        viewModelScope.launch { onResult(repo.testConnection(serverUrl, token)) }
    }

    /** Log in on the TV side with a 6-digit pairing code: redeem the full token + normalized server address. */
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
        _error.value = null
        repo.categories()
            .onSuccess { _categories.value = it.map { c -> c.name } }
            .onFailure { _error.value = it.message }
        repo.channels()
            .onSuccess { _channels.value = it }
            .onFailure { _error.value = it.message }
        repo.refreshFavorites()
        repo.now().onSuccess { _nowMap.value = it }
        _loading.value = false
    }

    fun loadEpg(uuid: String, date: String? = null) {
        android.util.Log.d("EPGDBG", "load start uuid=$uuid date=$date from=${Throwable().stackTrace.getOrNull(1)}")
        epgDate.value = date
        viewModelScope.launch {
            repo.epg(uuid, date)
                .onSuccess {
                    android.util.Log.d("EPGDBG", "load ok uuid=$uuid date=${it.date} programs=${it.programs.size}")
                    epgChannel.value = uuid
                    _epg.value = it
                }
                // 失败保留现有节目单：清空会让列表滚动位置归零（轮询超时即表现为"跳回第一行"）
                .onFailure { android.util.Log.w("EPGDBG", "load FAIL uuid=$uuid date=$date err=${it.message}") }
        }
    }

    /** Prepare live playback of a channel. */
    fun play(channel: Channel) {
        currentChannel.value = channel
        playUrl.value = null
        viewModelScope.launch { store.saveLastChannel(channel.uuid) }
        viewModelScope.launch {
            repo.playUrl(channel.uuid)
                .onSuccess { (_, url) ->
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

    /** 播放队列内上/下一个频道；返回新频道（无则 null）。
     *  队列为空时回退全频道列表按频道号排序（TV 上/下键换台走此路径）。 */
    fun playNeighbor(delta: Int): Channel? {
        val queue = playQueue.value.ifEmpty {
            _channels.value.sortedBy { it.num.toIntOrNull() ?: Int.MAX_VALUE }
        }
        val cur = currentChannel.value ?: return null
        val idx = queue.indexOfFirst { it.uuid == cur.uuid }
        if (idx < 0) return null
        val next = queue.getOrNull(idx + delta) ?: return null
        play(next)
        return next
    }

    fun toggleFavorite(channel: Channel) {
        viewModelScope.launch {
            if (repo.toggleFavorite(channel)) {
                _channels.value = _channels.value.map {
                    if (it.uuid == channel.uuid) it.copy(favorite = it.uuid in repo.favoriteUuids) else it
                }
            }
        }
    }
}
