package com.aboadam.downloader

import android.content.Context
import android.widget.Toast
import androidx.media3.ui.PlayerView

class PreviewPlayerController(
    private val context: Context,
    private val onSettings: () -> Unit
) {
    private var previewPlayer: VideoPreviewPlayer? = null
    private var attachedView: PlayerView? = null

    fun attach(playerView: PlayerView) {
        attachedView = playerView
        previewPlayer?.release()
        previewPlayer = VideoPreviewPlayer(context, playerView, { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }, onSettings)
    }

    fun loadStream(streamUrl: String?, audioUrl: String? = null, capturedHeaders: Map<String, String> = emptyMap()) {
        if (streamUrl.isNullOrBlank()) return
        val view = attachedView ?: return
        if (previewPlayer == null) attach(view)
        val rawHeaders = context.getSharedPreferences(
            "downloader_private_settings", Context.MODE_PRIVATE
        ).getString("http_headers", "").orEmpty()
        val headers = rawHeaders.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.contains(':') }
            .associate {
                val separator = it.indexOf(':')
                it.substring(0, separator).trim() to it.substring(separator + 1).trim()
            }
        previewPlayer?.playPreview(streamUrl, audioUrl = audioUrl, headers = headers + capturedHeaders)
    }

    fun setPlaybackSpeed(speed: Float) { previewPlayer?.setPlaybackSpeed(speed) }
    fun pause() { previewPlayer?.pause() }
    fun mute() { previewPlayer?.mute() }

    fun release() {
        previewPlayer?.release()
        previewPlayer = null
        attachedView = null
    }
}
