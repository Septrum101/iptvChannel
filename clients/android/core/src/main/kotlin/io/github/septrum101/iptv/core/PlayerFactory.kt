package io.github.septrum101.iptv.core

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ExoPlayer

/**
 * Shared ExoPlayer bootstrap: live streams are progressive MPEG-TS over
 * HTTP, catchup programs are HLS (auto-detected, but TS is hinted because
 * udpxy-style URLs have no extension).
 */
object PlayerFactory {

    fun create(context: Context, url: String, isLiveTs: Boolean = true): ExoPlayer {
        val player = ExoPlayer.Builder(context).build()
        player.setMediaItem(buildItem(url, isLiveTs))
        player.prepare()
        player.playWhenReady = true
        return player
    }

    fun switchTo(player: ExoPlayer, url: String, isLiveTs: Boolean = true) {
        player.setMediaItem(buildItem(url, isLiveTs), 0)
        player.prepare()
        player.playWhenReady = true
    }

    private fun buildItem(url: String, isLiveTs: Boolean): MediaItem {
        val builder = MediaItem.Builder().setUri(url)
        if (isLiveTs && !url.substringBefore('?').endsWith(".m3u8")) {
            builder.setMimeType(MimeTypes.VIDEO_MP2T)
        }
        return builder.build()
    }
}
