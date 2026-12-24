package com.aboadam.downloader

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebSettings
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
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
    private val context: Context,
    private val playerView: PlayerView,
    private val onError: (String) -> Unit,
    private val onSettings: () -> Unit
) {
    private val appContext = context.applicationContext
    private var exoPlayer: ExoPlayer? = null
    private var controls: View? = null
    private var fullscreenDialog: Dialog? = null
    private var muted = false

    fun playPreview(
        videoUrl: String,
        audioUrl: String? = null,
        headers: Map<String, String> = emptyMap()
    ) {
        releasePlaybackOnly()
        val userAgent = headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value
            ?.takeIf { it.isNotBlank() } ?: WebSettings.getDefaultUserAgent(appContext)
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10000)
            .setReadTimeoutMs(30000)
            .setDefaultRequestProperties(headers)
        val dataFactory = DefaultDataSource.Factory(appContext, httpFactory)
        val mediaFactory = DefaultMediaSourceFactory(dataFactory)
        // A larger rebuffer window reduces stalls on variable mobile/CDN connections.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(12000, 50000, 2500, 5000)
            .build()
        val player = ExoPlayer.Builder(appContext)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaFactory)
            .build()
        exoPlayer = player
        muted = false
        player.volume = 1f
        playerView.player = player
        playerView.useController = true
        playerView.setControllerShowTimeoutMs(4500)
        playerView.setControllerHideOnTouch(true)
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
        playerView.setKeepContentOnPlayerReset(true)
        installPlayerActions()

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

    private fun installPlayerActions() {
        controls?.let { (it.parent as? ViewGroup)?.removeView(it) }
        // Actions are children of Media3 native controller controls, not a permanent overlay.
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun action(icon: Int, description: String, click: () -> Unit): ImageButton =
            ImageButton(context).apply {
                setImageResource(icon)
                contentDescription = description
                setColorFilter(Color.WHITE)
                scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
                background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                setOnClickListener { click() }
                val size = (38 * context.resources.displayMetrics.density).toInt()
                layoutParams = LinearLayout.LayoutParams(size, size)
            }
        row.addView(action(android.R.drawable.ic_menu_manage, "إعدادات المشغل", onSettings))
        val muteButton = action(android.R.drawable.ic_lock_silent_mode_off, "كتم الصوت") {}
        muteButton.setOnClickListener {
            muted = !muted
            exoPlayer?.volume = if (muted) 0f else 1f
            muteButton.setImageResource(if (muted) android.R.drawable.ic_lock_silent_mode else android.R.drawable.ic_lock_silent_mode_off)
            muteButton.contentDescription = if (muted) "إلغاء كتم الصوت" else "كتم الصوت"
        }
        row.addView(muteButton)
        row.addView(action(android.R.drawable.ic_menu_crop, "ملء الشاشة", ::toggleFullscreen))
        val barId = context.resources.getIdentifier("exo_bottom_bar", "id", "androidx.media3.ui")
        val nativeBar = if (barId != 0) playerView.findViewById<ViewGroup>(barId) else null
        if (nativeBar != null) {
            nativeBar.addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else {
            row.visibility = View.GONE
            val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END)
            lp.bottomMargin = (48 * context.resources.displayMetrics.density).toInt()
            lp.marginEnd = (8 * context.resources.displayMetrics.density).toInt()
            playerView.addView(row, lp)
            val visibilityListener = PlayerView.ControllerVisibilityListener { visibility: Int -> row.visibility = visibility }
            playerView.setControllerVisibilityListener(visibilityListener)
        }
        controls = row
    }

    private fun toggleFullscreen() {
        if (fullscreenDialog != null) {
            fullscreenDialog?.dismiss()
            return
        }
        val parent = playerView.parent as? ViewGroup ?: return
        val oldIndex = parent.indexOfChild(playerView)
        val oldParams = playerView.layoutParams
        parent.removeView(playerView)
        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        fullscreenDialog = dialog
        val fullFrame = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            addView(playerView, FrameLayout.LayoutParams(-1, -1))
        }
        dialog.setContentView(fullFrame)
        dialog.window?.apply {
            setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN)
            setBackgroundDrawableResource(android.R.color.black)
            decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                )
        }
        dialog.setOnDismissListener {
            (playerView.parent as? ViewGroup)?.removeView(playerView)
            val index = oldIndex.coerceIn(0, parent.childCount)
            parent.addView(playerView, index, oldParams)
            fullscreenDialog = null
        }
        dialog.show()
        dialog.window?.setLayout(-1, -1)
    }

    fun setPlaybackSpeed(speed: Float) {
        exoPlayer?.playbackParameters = PlaybackParameters(speed)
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

    fun mute() {
        muted = true
        exoPlayer?.volume = 0f
    }

    private fun releasePlaybackOnly() {
        exoPlayer?.let {
            it.playWhenReady = false
            it.volume = 0f
            it.release()
        }
        exoPlayer = null
    }

    fun release() {
        fullscreenDialog?.dismiss()
        releasePlaybackOnly()
        controls?.let { (it.parent as? ViewGroup)?.removeView(it) }
        controls = null
        playerView.player = null
    }
}
