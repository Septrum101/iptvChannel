package io.github.septrum101.iptv.core

import kotlinx.serialization.Serializable

@Serializable
data class StatusResp(val version: String, val time: Long)

@Serializable
data class Category(val name: String, val count: Int)

@Serializable
data class Resolution(val name: String)

@Serializable
data class Channel(
    val uuid: String,
    val num: String = "",
    val name: String,
    val category: String = "",
    val hd: Boolean = false,
    val isShowBack: Boolean = false,
    val resolutions: List<Resolution> = emptyList(),
    val favorite: Boolean = false,
)

@Serializable
data class PlayUrl(val name: String, val url: String)

@Serializable
data class PlayResp(val channel: String, val urls: List<PlayUrl>)

@Serializable
data class Program(
    val name: String,
    val start: Long,
    val end: Long,
    val catchupUrl: String? = null,
)

@Serializable
data class EpgResp(val date: String, val programs: List<Program> = emptyList())

@Serializable
data class FavoritesReq(val channels: List<String>)

@Serializable
data class NowProgram(val name: String, val start: Long, val end: Long)
