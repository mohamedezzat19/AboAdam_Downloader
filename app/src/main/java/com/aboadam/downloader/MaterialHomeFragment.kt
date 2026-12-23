package com.aboadam.downloader

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.LinearProgressIndicator
import androidx.media3.ui.PlayerView
import com.yausername.youtubedl_android.mapper.VideoInfo
import java.net.URL

class MaterialHomeFragment : Fragment() {
    private val handler = Handler(Looper.getMainLooper())
    private var pendingPreview: Runnable? = null
    private var lastRequestedUrl: String = ""
    private var latestInfo: VideoInfo? = null
    private var playerController: PreviewPlayerController? = null
    private var playerView: PlayerView? = null
    private var previewImage: ImageView? = null
    private var previewCardView: MaterialCardView? = null
    private var titleView: TextView? = null
    private var statusView: TextView? = null
    private var urlInput: EditText? = null

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun card(context: Context): MaterialCardView = MaterialCardView(context).apply {
        radius = dp(22).toFloat()
        cardElevation = 0f
        strokeWidth = dp(1)
        strokeColor = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutlineVariant, android.graphics.Color.LTGRAY)
        setCardBackgroundColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceContainerLow, android.graphics.Color.WHITE))
    }

    private fun text(context: Context, value: String, size: Float = 14f, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, android.graphics.Color.BLACK))
        }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val activity = requireActivity() as MainActivity
        val context = requireContext()
        val scroll = ScrollView(context).apply { isFillViewport = true; clipToPadding = false }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(22))
        }
        scroll.addView(root)

        root.addView(text(context, "نزّل الفيديو أو الصوت بسهولة", 21f, true))
        root.addView(text(context, "الصق الرابط — هنجيب العنوان والصورة والجودات تلقائيًا", 13f).apply {
            alpha = .78f
            setPadding(0, dp(5), 0, dp(14))
        })

        val urlCard = card(context)
        val input = EditText(context).apply {
            hint = "https://www.youtube.com/watch?v=..."
            setSingleLine(true)
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = null
            val shared = activity.intent?.getStringExtra(android.content.Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) setText(shared.trim())
        }
        urlInput = input
        urlCard.addView(input, ViewGroup.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(urlCard, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        val previewCard = card(context).apply { visibility = View.GONE }
        previewCardView = previewCard
        val previewColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val thumb = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(190))
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceContainerHigh, android.graphics.Color.LTGRAY))
        }
        previewImage = thumb
        val title = text(context, "جاري تجهيز المعاينة...", 15f, true).apply {
            maxLines = 2
            setPadding(dp(2), dp(10), dp(2), dp(4))
        }
        titleView = title
        val status = text(context, "بانتظار بيانات الفيديو", 12f).apply { alpha = .75f }
        statusView = status
        val player = PlayerView(context).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(210)).apply { topMargin = dp(10) }
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            visibility = View.GONE
        }
        playerView = player
        previewColumn.addView(thumb)
        previewColumn.addView(title)
        previewColumn.addView(status)
        previewColumn.addView(player)
        previewCard.addView(previewColumn)
        root.addView(previewCard, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val videoButton = MaterialButton(context).apply {
            text = "فيديو"
            icon = ContextCompat.getDrawable(context, android.R.drawable.ic_media_play)
            layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(6) }
        }
        val audioButton = MaterialButton(context).apply {
            text = "صوت MP3"
            icon = ContextCompat.getDrawable(context, android.R.drawable.ic_lock_silent_mode_off)
            layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginStart = dp(6) }
        }
        modeRow.addView(videoButton)
        modeRow.addView(audioButton)
        root.addView(modeRow, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        videoButton.setOnClickListener { selectedMode = MainActivity.MODE_VIDEO; updateModeButtons(videoButton, audioButton) }
        audioButton.setOnClickListener { selectedMode = MainActivity.MODE_MP3; updateModeButtons(videoButton, audioButton) }
        videoButton.performClick()

        val qualityButton = MaterialButton(context).apply {
            text = "الجودات المتاحة"
            icon = ContextCompat.getDrawable(context, android.R.drawable.ic_menu_sort_by_size)
            setOnClickListener {
                val info = latestInfo
                if (info == null) requestPreview(true) else FormatPreviewSheet.show(context, info) { format, mode ->
                    selectedMode = mode
                    activity.startDownload(currentUrl(), mode, format)
                }
            }
        }
        root.addView(qualityButton, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) })

        val pathCard = card(context)
        val pathText = text(context, "مسار الحفظ\nDownloads / AboAdamDownloader", 13f).apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        pathCard.addView(pathText)
        root.addView(pathCard, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val downloadButton = MaterialButton(context).apply {
            text = "بدء التحميل"
            icon = ContextCompat.getDrawable(context, android.R.drawable.stat_sys_download)
            setOnClickListener {
                val url = currentUrl()
                if (url.isBlank()) Toast.makeText(context, "الصق رابط الفيديو أولًا", Toast.LENGTH_SHORT).show()
                else {
                    val info = latestInfo
                    if (info != null) FormatPreviewSheet.show(context, info) { format, mode -> activity.startDownload(url, mode, format) }
                    else activity.startDownload(url, selectedMode, null)
                }
            }
        }
        root.addView(downloadButton, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(10) })
        root.addView(text(context, "المحرك yt-dlp: ${EngineVersionHelper.get(context)}", 12f).apply {
            alpha = .7f
            setPadding(dp(4), dp(12), dp(4), 0)
        })

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                pendingPreview?.let(handler::removeCallbacks)
                val value = s?.toString()?.trim().orEmpty()
                if (value.isBlank() || !value.startsWith("http", true)) return
                pendingPreview = Runnable { requestPreview(false) }
                handler.postDelayed(pendingPreview!!, 650)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        }
        input.addTextChangedListener(watcher)
        if (input.text.isNotBlank()) {
            input.post { requestPreview(false) }
        }
        return scroll
    }

    private var selectedMode: String = MainActivity.MODE_VIDEO

    private fun updateModeButtons(video: MaterialButton, audio: MaterialButton) {
        video.isChecked = selectedMode == MainActivity.MODE_VIDEO
        audio.isChecked = selectedMode == MainActivity.MODE_MP3
        video.isCheckable = true
        audio.isCheckable = true
    }

    private fun currentUrl(): String = urlInput?.text?.toString()?.trim().orEmpty()

    private fun requestPreview(showSheet: Boolean) {
        val url = currentUrl()
        if (url.isBlank() || url == lastRequestedUrl && latestInfo != null) {
            if (showSheet) latestInfo?.let { info ->
                FormatPreviewSheet.show(requireContext(), info) { format, mode ->
                    (activity as MainActivity).startDownload(url, mode, format)
                }
            }
            return
        }
        lastRequestedUrl = url
        latestInfo = null
        titleView?.text = "جاري استخراج العنوان والصورة..."
        statusView?.text = "استخراج سريع للصيغ المتاحة"
        previewCardView?.visibility = View.VISIBLE
        val host = activity as? MainActivity ?: return
        host.previewFormats(url, showSheet = false, onInfo = { info ->
            if (!isAdded) return@previewFormats
            latestInfo = info
            titleView?.text = info.title.orEmpty().ifBlank { "معاينة الفيديو" }
            statusView?.text = "تم العثور على ${info.formats.orEmpty().size} صيغة • yt-dlp"
            val imageUrl = info.thumbnail
            if (!imageUrl.isNullOrBlank()) Thread {
                val bitmap = runCatching { URL(imageUrl).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
                if (bitmap != null && isAdded) activity?.runOnUiThread { previewImage?.setImageBitmap(bitmap) }
            }.start()
            val formats = info.formats.orEmpty()
            val muxed = formats.firstOrNull { !it.url.isNullOrBlank() && it.vcodec?.contains("none", true) != true && !it.acodec.isNullOrBlank() }
            val videoOnly = formats.filter { !it.url.isNullOrBlank() && it.vcodec?.contains("none", true) != true && it.height > 0 }.maxByOrNull { it.height }
            val audioOnly = formats.filter { !it.url.isNullOrBlank() && (it.vcodec == "none" || it.height == 0) && !it.acodec.isNullOrBlank() }.maxByOrNull { it.abr }
            val previewVideoUrl = muxed?.url ?: videoOnly?.url ?: info.url
            val previewAudioUrl = if (muxed == null) audioOnly?.url else null
            val pv = playerView
            if (pv != null && !previewVideoUrl.isNullOrBlank()) {
                pv.visibility = View.VISIBLE
                if (playerController == null) {
                    playerController = PreviewPlayerController(requireContext().applicationContext).also { it.attach(pv) }
                }
                playerController?.loadStream(previewVideoUrl, previewAudioUrl)
            }
            if (showSheet) FormatPreviewSheet.show(requireContext(), info) { format, mode -> host.startDownload(url, mode, format) }
        }, showSheet = false)
    }

    override fun onPause() {
        playerController?.pause()
        super.onPause()
    }

    override fun onDestroyView() {
        pendingPreview?.let(handler::removeCallbacks)
        playerController?.release()
        playerController = null
        playerView = null
        previewImage = null
        previewCardView = null
        titleView = null
        statusView = null
        urlInput = null
        super.onDestroyView()
    }
}
