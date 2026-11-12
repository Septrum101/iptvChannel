package io.github.septrum101.iptv.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Single repository shared by the mobile and TV apps. Configure once after
 * login (or from persisted settings on cold start).
 */
class IptvRepository {
    @Volatile private var api: IptvApi? = null
    @Volatile private var token: String = ""

    val configured: Boolean get() = api != null && token.isNotBlank()

    fun configure(serverUrl: String, token: String) {
        this.api = IptvApi.create(serverUrl)
        this.token = token
    }

    private fun requireApi(): IptvApi =
        api ?: throw IllegalStateException("repository not configured")

    suspend fun testConnection(serverUrl: String, token: String): Result<StatusResp> =
        withContext(Dispatchers.IO) {
            runCatching { IptvApi.create(serverUrl).status(token) }
        }

    suspend fun categories(): Result<List<Category>> = withContext(Dispatchers.IO) {
        runCatching { requireApi().categories(token) }
    }

    suspend fun channels(category: String? = null, search: String? = null): Result<List<Channel>> =
        withContext(Dispatchers.IO) {
            runCatching { requireApi().channels(token, category, search) }
        }

    suspend fun favorites(): Result<List<Channel>> = withContext(Dispatchers.IO) {
        runCatching { requireApi().favorites(token) }
    }

    /** 当前各频道正在播放的节目（服务端 30s 缓存） */
    suspend fun now(): Result<Map<String, NowProgram>> = withContext(Dispatchers.IO) {
        runCatching { requireApi().now(token) }
    }

    suspend fun saveFavorites(uuids: List<String>): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { requireApi().putFavorites(token, FavoritesReq(uuids)) }
    }

    /** Returns the ready-to-play live URL (token appended). */
    suspend fun playUrl(uuid: String): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val resp = requireApi().play(uuid, token)
            val url = resp.urls.firstOrNull()?.url ?: error("频道没有可用播放地址")
            resp.channel to appendToken(url)
        }
    }

    suspend fun tvCode(): Result<TvCodeResp> =
        runCatching { requireApi().tvCode(token) }

    /** 兑换电视配对码；serverUrl 单独传入，电视端尚未 configure 时也可调用。 */
    suspend fun redeem(serverUrl: String, code: String): Result<RedeemResp> =
        runCatching { IptvApi.create(serverUrl).redeem(RedeemReq(code)) }

    suspend fun epg(uuid: String, date: String? = null): Result<EpgResp> =
        withContext(Dispatchers.IO) {
            runCatching { requireApi().epg(uuid, token, date) }
        }

    /** Cache of favorite uuids for optimistic toggling. */
    @Volatile var favoriteUuids: Set<String> = emptySet()
        private set

    suspend fun refreshFavorites() {
        favorites().onSuccess { list -> favoriteUuids = list.map { it.uuid }.toSet() }
    }

    suspend fun toggleFavorite(channel: Channel): Boolean {
        val next = if (channel.uuid in favoriteUuids) {
            favoriteUuids - channel.uuid
        } else {
            favoriteUuids + channel.uuid
        }
        val ok = saveFavorites(next.toList()).isSuccess
        if (ok) favoriteUuids = next
        return ok
    }

    private fun appendToken(url: String): String =
        if (url.contains("token=")) url else "$url?token=$token"
}
