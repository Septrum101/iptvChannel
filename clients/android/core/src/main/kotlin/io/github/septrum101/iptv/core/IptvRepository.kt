package io.github.septrum101.iptv.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException

/** The server rejected the pairing code itself (unknown/expired/used). */
class InvalidPairingCodeException : Exception("配对码无效或已过期")

/**
 * Single repository shared by the mobile and TV apps. Configure once after
 * login (or from persisted settings on cold start).
 */
class IptvRepository {
    @Volatile private var api: IptvApi? = null
    @Volatile private var token: String = ""

    val configured: Boolean get() = api != null && token.isNotBlank()

    /** Blank settings count as "not configured": the repository is reset (for logging out), so no further requests go out with the old token. */
    fun configure(serverUrl: String, token: String) {
        if (serverUrl.isBlank() || token.isBlank()) {
            this.api = null
            this.token = ""
            return
        }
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

    /** The programme on air now on every channel (cached for 30s by the server) */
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

    /** Redeems a TV pairing code; serverUrl is passed in separately, so this also works before the TV end has called configure.
     *  Scheme-less input gets http:// prefixed so Retrofit's baseUrl doesn't throw.
     *  HTTP 404 (code rejected) is surfaced as [InvalidPairingCodeException] so callers
     *  can tell "wrong code" from connectivity failures. */
    suspend fun redeem(serverUrl: String, code: String): Result<RedeemResp> =
        runCatching {
            val base = serverUrl.trim().let { if (it.startsWith("http")) it else "http://$it" }
            try {
                IptvApi.create(base).redeem(RedeemReq(code))
            } catch (e: HttpException) {
                if (e.code() == 404) throw InvalidPairingCodeException() else throw e
            }
        }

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
