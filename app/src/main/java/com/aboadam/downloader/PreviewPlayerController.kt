package com.aboadam.downloader

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

class PreviewPlayerController(context: Context) {
    val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext).build()

    fun attach(playerView: PlayerView) {
        playerView.player = player
    }

    fun loadStream(streamUrl: String?) {
        if (streamUrl.isNullOrBlank()) return
        player.setMediaItem(MediaItem.fromUri(streamUrl))
        player.prepare()
        player.playWhenReady = false
    }

    fun pause() {
        player.playWhenReady = false
        player.pause()
    }

    fun release() {
        player.release()
    }
}
