package io.github.septrum101.iptv.app

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.septrum101.iptv.core.Channel
import io.github.septrum101.iptv.core.EpgResp
import io.github.septrum101.iptv.core.InvalidPairingCodeException
import io.github.septrum101.iptv.core.IptvRepository
import io.github.septrum101.iptv.core.NowProgram
import io.github.septrum101.iptv.core.Program
import io.github.septrum101.iptv.core.Settings
import io.github.septrum101.iptv.core.SettingsStore
import io.github.septrum101.iptv.core.StatusResp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Schedules kept in the in-memory cache (about 10 KB each). */
private const val EPG_CACHE_MAX = 48

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val store = SettingsStore(app)
    val repo = IptvRepository()

    val settings = mutableStateOf(Settings("", ""))
    /** Whether the settings have been read from disk yet (so paired users never see the login page flash). */
    val ready = mutableStateOf(false)

    /** The channel watched last, so a cold start can go straight to the player. */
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
    /** The programme being caught up on (null = live): the panel's schedule positions and highlights follow it. */
    val catchupProgram = mutableStateOf<Program?>(null)
    val epgDate = mutableStateOf<String?>(null) // null = today
    /** The channel the current _epg belongs to (checked while new data is awaited after a zap) */
    val epgChannel = mutableStateOf<String?>(null)

    /** The play queue in list order, for next/previous channel from the player */
    val playQueue = mutableStateOf<List<Channel>>(emptyList())

    private val todayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    /** Fills nowMap from the loaded day's schedule: the programme on air is the one with
     *  start <= now < end. The EPG is synced twice a day and is a whole-day timetable, so it
     *  never goes stale within the day, and a purely local match is enough to keep this current. */
    private fun updateNowFromEpg(uuid: String, programs: List<Program>) {
        val now = System.currentTimeMillis() / 1000
        val cur = programs.firstOrNull { it.start <= now && now < it.end } ?: return
        _nowMap.value = _nowMap.value + (uuid to NowProgram(cur.name, cur.start, cur.end))
    }

    private var lastNowAt = 0L

    /** Fetches every channel's current programme at once (for edge triggers such as opening the menu); throttled to 30s to match the server's /now cache. */
    fun refreshNow(force: Boolean = false) {
        val t = System.currentTimeMillis()
        if (!force && t - lastNowAt < 30_000) return
        lastNowAt = t
        viewModelScope.launch {
            repo.now().onSuccess { _nowMap.value = it }
        }
    }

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
        viewModelScope.launch {
            // Programmes roll over while the user stays on one channel: every 30s the current channel
            // is recomputed from the loaded schedule, with no network.
            while (isActive) {
                delay(30_000)
                val ch = currentChannel.value ?: continue
                val epg = _epg.value
                if (epgChannel.value == ch.uuid && epg?.date == todayFmt.format(Date())) {
                    updateNowFromEpg(ch.uuid, epg.programs)
                }
            }
        }
        viewModelScope.launch {
            // /now as the low-frequency fallback: refreshes the other channels' current programmes (one
            // full response; the server caches it for 30s).
            while (isActive) {
                delay(300_000)
                if (settings.value.configured) refreshNow()
            }
        }
    }

    /** Saves the connection settings (server/token); the flow pushes settings again and the repository is reconfigured from it. */
    fun saveConnection(serverUrl: String, token: String) {
        viewModelScope.launch { store.save(serverUrl, token) }
    }

    /** Saves the player display switches (clock/battery). */
    fun saveDisplay(showClock: Boolean, showBattery: Boolean) {
        viewModelScope.launch { store.saveDisplay(showClock, showBattery) }
    }

    /** Logs out: clears the stored credentials and the in-memory state (display preferences are
     *  kept); the caller navigates back to the login page. keepServer=true also keeps the server
     *  address, so re-pairing a TV only takes the digits and the URL need not be retyped on a D-pad. */
    fun logout(keepServer: Boolean = false) {
        viewModelScope.launch {
            store.clearCredentials(keepServer)
            val keptUrl = if (keepServer) settings.value.serverUrl else ""
            settings.value = Settings(keptUrl, "")
            bootChannel.value = null
            currentChannel.value = null
            playUrl.value = null
            isLive.value = true
            _channels.value = emptyList()
            _categories.value = emptyList()
            _epg.value = null
            epgChannel.value = null
            epgCache.clear()
            _nowMap.value = emptyMap()
            _error.value = null
            repo.configure("", "")
        }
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
                .onFailure {
                    // 404 = the server saw the request and rejected the code; anything else
                    // (DNS/timeout/bad URL) is a connectivity problem, not a wrong code.
                    val msg = if (it is InvalidPairingCodeException) it.message ?: "配对码无效或已过期"
                    else "无法连接服务器：${it.message}"
                    onDone(false, msg)
                }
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
        refreshNow(force = true)
        _loading.value = false
    }

    /** A cached schedule older than this is shown at once and re-fetched in the background. */
    private val epgFreshMs = 3 * 60_000L

    /** Today's keeps changing (a programme gets its catch-up URL as it goes off air), so a cached
     *  copy is trusted for one poll period only. */
    private val epgTodayFreshMs = 30_000L

    /** Recent channel|day schedules. The TV cursor previews neighbouring channels back and forth
     *  and a re-opened panel returns to the last row, so most of these are seen again. */
    private val epgCache = LinkedHashMap<String, Pair<Long, EpgResp>>(64, 0.75f, true)

    /** Only the latest request may update the screen (see [loadEpg]). */
    private var epgRequest = 0

    /**
     * For today's and yesterday's schedule the server answers with the stored copy and refreshes
     * it in the background only when a programme is already off air without its catch-up URL. The
     * request that triggered the refresh therefore still shows the badges missing, so ask again
     * this soon after such an answer: the badges then show up in seconds rather than at the next
     * 30s poll. Bounded per view (see [loadEpg]), as some programmes never get a URL.
     */
    private val epgRecheckDelays = longArrayOf(3_000, 5_000, 8_000, 12_000)
    private var epgRecheckJob: Job? = null
    private var epgRechecks = 0

    /**
     * Load one channel/day into [epg]. A cached copy is shown at once and only re-fetched once
     * older than [epgFreshMs] ([epgTodayFreshMs] for today); [fresh] skips the cache (the
     * periodic poll, so catch-up URLs show up). Only the latest request may update the screen:
     * with the TV cursor previewing neighbouring channels, an older response arriving late must
     * not replace the newer one. On failure the schedule on screen is kept: clearing it would
     * reset the list's scroll position (a poll timeout would read as "jumped back to the first
     * row"). A load that is not [fresh] is a view of its own: the catch-up rechecks start over.
     */
    fun loadEpg(uuid: String, date: String? = null, fresh: Boolean = false) {
        android.util.Log.d("EPGDBG", "load start uuid=$uuid date=$date fresh=$fresh")
        epgDate.value = date
        val seq = ++epgRequest
        epgRecheckJob?.cancel()
        if (!fresh) epgRechecks = 0
        // null means today: key the copy by the day, so the poll refreshes the one a plain load
        // reads back (keyed by the raw date they were two entries, and the poll never touched the
        // copy a channel was first shown from)
        val today = todayFmt.format(Date())
        val key = "$uuid|${date ?: today}"
        val freshMs = if (date == null || date == today) epgTodayFreshMs else epgFreshMs
        if (!fresh) {
            epgCache[key]?.let { (at, resp) ->
                applyEpg(uuid, resp)
                if (System.currentTimeMillis() - at < freshMs) return
            }
        }
        viewModelScope.launch {
            repo.epg(uuid, date)
                .onSuccess {
                    android.util.Log.d("EPGDBG", "load ok uuid=$uuid date=${it.date} programs=${it.programs.size} latest=${seq == epgRequest}")
                    epgCache[key] = System.currentTimeMillis() to it
                    while (epgCache.size > EPG_CACHE_MAX) epgCache.remove(epgCache.keys.first())
                    // superseded by a newer request: keep the copy, leave the screen alone
                    if (seq != epgRequest) return@onSuccess
                    applyEpg(uuid, it)
                    scheduleEpgRecheck(uuid, it)
                }
                .onFailure { android.util.Log.w("EPGDBG", "load FAIL uuid=$uuid date=$date err=${it.message}") }
        }
    }

    /** See [epgRecheckDelays]. Called for an answer that went on screen and, as the server sees it,
     *  still has a programme off air without its catch-up URL; a newer request cancels the wait. */
    private fun scheduleEpgRecheck(uuid: String, resp: EpgResp) {
        val nowMs = System.currentTimeMillis()
        val today = todayFmt.format(Date(nowMs))
        val yesterday = todayFmt.format(Date(nowMs - 86_400_000L))
        if (resp.date != today && resp.date != yesterday) return
        val nowSec = nowMs / 1000
        if (resp.programs.none { it.end <= nowSec && it.catchupUrl == null }) return
        val wait = epgRecheckDelays.getOrNull(epgRechecks) ?: return
        epgRechecks++
        epgRecheckJob = viewModelScope.launch {
            delay(wait)
            epgRecheckJob = null
            loadEpg(uuid, resp.date, fresh = true)
        }
    }

    private fun applyEpg(uuid: String, resp: EpgResp) {
        epgChannel.value = uuid
        _epg.value = resp
        // Update on selection: the day's schedule is already in hand, so match locally and fill in
        // now at once, instead of waiting for the /now fallback poll.
        if (resp.date == todayFmt.format(Date())) updateNowFromEpg(uuid, resp.programs)
    }

    /** Prepare live playback of a channel. */
    fun play(channel: Channel) {
        currentChannel.value = channel
        playUrl.value = null
        catchupProgram.value = null
        viewModelScope.launch { store.saveLastChannel(channel.uuid) }
        viewModelScope.launch {
            repo.playUrl(channel.uuid)
                .onSuccess { (_, url) ->
                    // Zapped past while this request was in flight (holding a direction key fires
                    // these far faster than they answer): a late answer must not take the screen
                    if (currentChannel.value?.uuid != channel.uuid) return@onSuccess
                    isLive.value = true
                    playUrl.value = url
                }
                .onFailure {
                    if (currentChannel.value?.uuid == channel.uuid) _error.value = "获取播放地址失败: ${it.message}"
                }
        }
    }

    /** Watches a programme on catch-up (HLS straight from the CDN). The programme itself is
     *  remembered: the panel's schedule positions and highlights follow it. The programme belongs
     *  to the channel whose schedule is on screen, which on TV may only be where the cursor rests:
     *  watching its catch-up means switching to that channel. */
    fun playCatchup(program: Program) {
        val url = program.catchupUrl ?: return
        // The programme belongs to the channel whose schedule is on screen. On TV that can be a
        // channel the cursor is only resting on: watching its catch-up means switching to it, so
        // that "back to live", the overlay and the last-channel memory all follow.
        val owner = epgChannel.value?.let { u -> _channels.value.firstOrNull { it.uuid == u } }
        if (owner != null && currentChannel.value?.uuid != owner.uuid) {
            currentChannel.value = owner
            viewModelScope.launch { store.saveLastChannel(owner.uuid) }
        }
        isLive.value = false
        playUrl.value = url
        catchupProgram.value = program
    }

    fun backToLive() {
        currentChannel.value?.let { play(it) }
    }

    /** Steps to the previous/next channel in the play queue and returns it (null if there is none).
     *  With an empty queue it falls back to every channel sorted by number (channel up/down on the
     *  TV take this path). */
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
