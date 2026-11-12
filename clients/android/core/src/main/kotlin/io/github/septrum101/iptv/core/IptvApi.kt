package io.github.septrum101.iptv.core

import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

interface IptvApi {
    @GET("api/v2/status")
    suspend fun status(@Query("token") token: String): StatusResp

    @GET("api/v2/categories")
    suspend fun categories(@Query("token") token: String): List<Category>

    @GET("api/v2/channels")
    suspend fun channels(
        @Query("token") token: String,
        @Query("category") category: String? = null,
        @Query("search") search: String? = null,
    ): List<Channel>

    @GET("api/v2/channels/{uuid}/play")
    suspend fun play(@Path("uuid") uuid: String, @Query("token") token: String): PlayResp

    @GET("api/v2/channels/{uuid}/epg")
    suspend fun epg(
        @Path("uuid") uuid: String,
        @Query("token") token: String,
        @Query("date") date: String? = null,
    ): EpgResp

    @GET("api/v2/now")
    suspend fun now(@Query("token") token: String): Map<String, NowProgram>

    @GET("api/v2/favorites")
    suspend fun favorites(@Query("token") token: String): List<Channel>

    @PUT("api/v2/favorites")
    suspend fun putFavorites(@Query("token") token: String, @Body body: FavoritesReq)

    @POST("api/v2/tvcode")
    suspend fun tvCode(@Query("token") token: String): TvCodeResp

    @POST("api/v2/pairing/redeem")
    suspend fun redeem(@Body body: RedeemReq): RedeemResp

    companion object {
        fun create(baseUrl: String): IptvApi {
            val base = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
            val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
            return Retrofit.Builder()
                .baseUrl(base)
                .client(
                    OkHttpClient.Builder()
                        .connectTimeout(8, TimeUnit.SECONDS)
                        .readTimeout(15, TimeUnit.SECONDS)
                        .build()
                )
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(IptvApi::class.java)
        }
    }
}
