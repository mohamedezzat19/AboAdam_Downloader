package com.aboadam.downloader

import android.content.Context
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.media3.ui.PlayerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.yausername.youtubedl_android.mapper.VideoInfo
import coil.load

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
    private var previewStreamUrl: String? = null

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun card(context: Context): MaterialCardView = MaterialCardView(context).apply {
        radius = dp(18).toFloat()
        cardElevation = dp(2).toFloat()
        strokeWidth = dp(1)
        strokeColor = 0x664EA8DE
        setCardBackgroundColor(0xFF1E2D4D.toInt())
    }

    private fun text(context: Context, value: String, size: Float = 14f, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(android.graphics.Color.WHITE)
        }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val activity = requireActivity() as MainActivity
        val context = requireContext()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }

        val urlCard = card(context)
        val input = EditText(context).apply {
            hint = "الصق الرابط هنا"
            setSingleLine(true)
            textSize = 14f
            setTextColor(0xFFF1FAEE.toInt())
            setHintTextColor(0xFFB8C7E0.toInt())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = null
            val shared = activity.intent?.getStringExtra(android.content.Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) setText(shared.trim())
        }
        urlInput = input
        urlCard.addView(input, ViewGroup.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(urlCard, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        val status = text(context, "الصق رابط فيديو لعرض المعاينة والجودات", 12f).apply {
            alpha = .82f
            setPadding(dp(4), dp(8), dp(4), dp(6))
        }
        statusView = status
        root.addView(status)

        val previewCard = card(context).apply { isClickable = true; isFocusable = true }
        previewCardView = previewCard
        val previewFrame = FrameLayout(context)
        val thumb = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "صورة معاينة الفيديو"
            setBackgroundColor(0xFF263A5E.toInt())
        }
        previewImage = thumb
        previewFrame.addView(thumb, FrameLayout.LayoutParams(-1, -1))

        val title = text(context, "ستظهر صورة وعنوان الفيديو هنا", 14f, true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(0xB30B132B.toInt())
        }
        titleView = title
        previewFrame.addView(title, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        val qualityButtons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val videoButton = com.google.android.material.button.MaterialButton(context).apply {
            text = "فيديو"
            textSize = 12f
            minWidth = dp(0)
            minimumWidth = dp(0)
            icon = ContextCompat.getDrawable(context, android.R.drawable.presence_video_online)
            iconTint = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
            iconPadding = dp(5)
            setTextColor(android.graphics.Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xCC2B3345.toInt())
            cornerRadius = dp(12)
            contentDescription = "جودات الفيديو"
        }
        val audioButton = com.google.android.material.button.MaterialButton(context).apply {
            text = "موسيقى"
            textSize = 12f
            minWidth = dp(0)
            minimumWidth = dp(0)
            icon = ContextCompat.getDrawable(context, android.R.drawable.ic_lock_silent_mode_off)
            iconTint = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
            iconPadding = dp(5)
            setTextColor(android.graphics.Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xCC2B3345.toInt())
            cornerRadius = dp(12)
            contentDescription = "جودات الصوت والموسيقى"
        }
        qualityButtons.addView(videoButton, LinearLayout.LayoutParams(dp(92), dp(42)))
        qualityButtons.addView(audioButton, LinearLayout.LayoutParams(dp(100), dp(42)).apply {
            marginStart = dp(8)
        })
        previewFrame.addView(qualityButtons, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ).apply { setMargins(dp(12), dp(12), dp(12), dp(12)) })
        previewCard.addView(previewFrame)
        root.addView(previewCard, LinearLayout.LayoutParams(-1, dp(210)).apply {
            topMargin = dp(4)
            bottomMargin = dp(8)
        })

        val player = PlayerView(context).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(174))
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            visibility = View.GONE
            setBackgroundColor(0xFF090D16.toInt())
        }
        playerView = player
        root.addView(player)

        previewCard.setOnClickListener {
            val stream = previewStreamUrl
            if (stream.isNullOrBlank()) {
                Toast.makeText(context, "انتظر حتى تنتهي معاينة الرابط", Toast.LENGTH_SHORT).show()
            } else {
                player.visibility = View.VISIBLE
                if (playerController == null) playerController = PreviewPlayerController(context)
                playerController?.attach(player)
                playerController?.loadStream(stream)
            }
        }

        fun showFormats(initialTab: Int) {
            val info = latestInfo
            if (info == null) {
                requestPreview(false)
                Toast.makeText(context, "جاري استخراج الجودات...", Toast.LENGTH_SHORT).show()
            } else {
                showDownloadOptions(info, initialTab, currentUrl())
            }
        }
        videoButton.setOnClickListener { showFormats(1) }
        audioButton.setOnClickListener { showFormats(0) }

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
        if (input.text.isNotBlank()) input.post { requestPreview(false) }
        return root
    }

    private fun showDownloadOptions(info: VideoInfo, initialTab: Int, url: String) {
        val formats = info.formats.orEmpty()
        val videos = formats.filter {
            it.vcodec?.contains("none", true) != true && (it.height > 0 || !it.vcodec.isNullOrBlank())
        }.sortedWith(compareByDescending<com.yausername.youtubedl_android.mapper.VideoFormat> { it.height }
            .thenByDescending { it.tbr })
        val audios = formats.filter {
            it.vcodec?.contains("none", true) == true && !it.acodec.isNullOrBlank()
        }.sortedByDescending { it.abr }
        com.aboadam.downloader.ui.DownloadOptionsBottomSheet.show(
            requireContext(),
            info.title.orEmpty().ifBlank { "تخصيص التنزيل" },
            info.uploader.orEmpty(),
            "/Download/AboAdamDownloader",
            videos,
            audios,
            initialTab
        ) { format, mode, options ->
            (activity as? MainActivity)?.startDownload(url, mode, format, options)
        }
    }

    private fun currentUrl(): String = urlInput?.text?.toString()?.trim().orEmpty()

    private fun requestPreview(showSheet: Boolean) {
        val url = currentUrl()
        if (url.isBlank()) return
        if (url == lastRequestedUrl && latestInfo != null) {
            if (showSheet) latestInfo?.let { info ->
                showDownloadOptions(info, 1, url)
            }
            return
        }
        lastRequestedUrl = url
        latestInfo = null
        previewStreamUrl = null
        titleView?.text = "جاري استخراج عنوان وصورة الفيديو..."
        statusView?.text = "جاري جلب بيانات الفيديو والصيغ"
        previewCardView?.visibility = View.VISIBLE
        playerView?.visibility = View.GONE
        val host = activity as? MainActivity ?: return
        host.previewFormats(url, showSheet = false, onInfo = { info ->
            if (!isAdded) return@previewFormats
            latestInfo = info
            previewStreamUrl = info.url?.takeIf { it.isNotBlank() }
            titleView?.text = info.title.orEmpty().ifBlank { "معاينة الفيديو" }
            statusView?.text = "تم العثور على ${info.formats.orEmpty().size} صيغة • اضغط على البطاقة للتشغيل"
            val imageUrl = info.thumbnail
            if (!imageUrl.isNullOrBlank()) {
                previewImage?.load(imageUrl) {
                    crossfade(true)
                    placeholder(android.R.drawable.ic_menu_gallery)
                    error(android.R.drawable.ic_menu_report_image)
                }
            }
            // Playback starts only after the user taps the preview card, never during extraction.
            playerView?.visibility = View.GONE
            if (showSheet) showDownloadOptions(info, 1, url)
        })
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
        previewStreamUrl = null
        super.onDestroyView()
    }
}
