package io.github.septrum101.iptv.core

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer

/**
 * Shared ExoPlayer bootstrap: live streams are progressive MPEG-TS over
 * HTTP, catchup programs are proxied HLS. Mime types are set explicitly
 * because proxy URLs carry no file extension.
 */
object PlayerFactory {

    fun create(context: Context, url: String, isLiveTs: Boolean = true): ExoPlayer {
        // FFmpeg extension first: software decoding as the fallback where the platform lacks decoders for MP2 and other IPTV audio
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)
        val player = ExoPlayer.Builder(context, renderersFactory).build()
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
        val path = url.substringBefore('?')
        when {
            path.endsWith(".m3u8") || path.contains("/hls/pl/") ->
                builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            isLiveTs ->
                builder.setMimeType(MimeTypes.VIDEO_MP2T)
        }
        return builder.build()
    }
}
