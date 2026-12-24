package com.aboadam.downloader

import android.content.Context
import android.net.Uri
import android.webkit.WebSettings
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

@OptIn(UnstableApi::class)
class VideoPreviewPlayer(
    context: Context,
    private val playerView: PlayerView,
    private val onError: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private var exoPlayer: ExoPlayer? = null

    fun playPreview(
        videoUrl: String,
        audioUrl: String? = null,
        headers: Map<String, String> = emptyMap()
    ) {
        release()
        val userAgent = headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value
            ?.takeIf { it.isNotBlank() } ?: WebSettings.getDefaultUserAgent(appContext)
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(7000)
            .setReadTimeoutMs(15000)
            .setDefaultRequestProperties(headers)
        val dataFactory = DefaultDataSource.Factory(appContext, httpFactory)
        val mediaFactory = DefaultMediaSourceFactory(dataFactory)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(2500, 15000, 700, 1800)
            .build()
        val player = ExoPlayer.Builder(appContext)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaFactory)
            .build()
        exoPlayer = player
        player.volume = 1f
        playerView.player = player
        playerView.useController = true
        playerView.setControllerShowTimeoutMs(4500)
        playerView.setControllerHideOnTouch(true)
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
        playerView.setKeepContentOnPlayerReset(true)

        val videoSource = mediaFactory.createMediaSource(buildMediaItem(videoUrl, false))
        val finalSource = if (!audioUrl.isNullOrBlank() && audioUrl != videoUrl) {
            MergingMediaSource(
                videoSource,
                mediaFactory.createMediaSource(buildMediaItem(audioUrl, true))
            )
        } else videoSource

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) playerView.showController()
            }
            override fun onPlayerError(error: PlaybackException) {
                onError("فشل تشغيل المعاينة: ${error.errorCodeName} • ${error.localizedMessage ?: "رابط غير مدعوم"}")
            }
        })
        player.setMediaSource(finalSource)
        player.prepare()
        player.playWhenReady = true
    }

    private fun buildMediaItem(rawUrl: String, audio: Boolean): MediaItem {
        val uri = Uri.parse(rawUrl)
        val path = uri.lastPathSegment.orEmpty().lowercase()
        val mime = when {
            path.endsWith(".m3u8") || rawUrl.contains("manifest/hls", true) -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".mpd") || rawUrl.contains("manifest/dash", true) -> MimeTypes.APPLICATION_MPD
            path.endsWith(".mp4") || path.endsWith(".m4v") ->
                if (audio) MimeTypes.AUDIO_MP4 else MimeTypes.VIDEO_MP4
            path.endsWith(".webm") ->
                if (audio) MimeTypes.AUDIO_WEBM else MimeTypes.VIDEO_WEBM
            path.endsWith(".m4a") -> MimeTypes.AUDIO_MP4
            path.endsWith(".mp3") -> MimeTypes.AUDIO_MPEG
            path.endsWith(".aac") -> MimeTypes.AUDIO_AAC
            else -> null
        }
        val builder = MediaItem.Builder().setUri(uri)
        if (mime != null) builder.setMimeType(mime)
        return builder.build()
    }

    fun pause() {
        exoPlayer?.let {
            it.playWhenReady = false
            it.pause()
            it.volume = 0f
        }
    }

    fun mute() { exoPlayer?.volume = 0f }

    fun release() {
        exoPlayer?.let {
            it.playWhenReady = false
            it.volume = 0f
            it.release()
        }
        exoPlayer = null
        playerView.player = null
    }
}
