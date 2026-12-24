package com.aboadam.downloader

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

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
        val requestHeaders = buildMap {
            put("User-Agent", DEFAULT_USER_AGENT)
            putAll(headers)
        }
        val client = OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        val dataSourceFactory = OkHttpDataSource.Factory(client)
            .setDefaultRequestProperties(requestHeaders)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(12_000, 60_000, 1_500, 5_000)
            .build()
        val player = ExoPlayer.Builder(appContext)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
        exoPlayer = player
        playerView.player = player
        playerView.useController = true
        playerView.setControllerShowTimeoutMs(5000)
        playerView.setControllerHideOnTouch(true)
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
        playerView.setKeepContentOnPlayerReset(true)

        val videoSource = mediaSourceFactory.createMediaSource(
            MediaItem.fromUri(Uri.parse(videoUrl))
        )
        val finalSource = if (!audioUrl.isNullOrBlank() && audioUrl != videoUrl) {
            val audioSource = mediaSourceFactory.createMediaSource(
                MediaItem.fromUri(Uri.parse(audioUrl))
            )
            MergingMediaSource(videoSource, audioSource)
        } else videoSource

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                onError("فشل تشغيل المعاينة: ${error.localizedMessage ?: "رابط غير مدعوم"}")
            }
        })
        player.setMediaSource(finalSource)
        player.prepare()
        player.playWhenReady = true
    }

    fun pause() {
        exoPlayer?.pause()
    }

    fun release() {
        exoPlayer?.release()
        exoPlayer = null
        playerView.player = null
    }

    companion object {
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
