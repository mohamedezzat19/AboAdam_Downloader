package com.aboadam.downloader

import android.content.Context
import android.content.Intent
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageButton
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.media3.ui.PlayerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.yausername.youtubedl_android.mapper.VideoInfo
import com.aboadam.downloader.ui.CapturedStreamOption
import org.json.JSONObject
import coil.load

class MaterialHomeFragment : Fragment() {
    private val handler = Handler(Looper.getMainLooper())
    private var pendingPreview: Runnable? = null
    private var lastRequestedUrl: String = ""
    private var latestInfo: VideoInfo? = null
    private var capturedPageTitle: String = ""
    private var playerController: PreviewPlayerController? = null
    private var playerView: PlayerView? = null
    private var previewImage: ImageView? = null
    private var previewCardView: MaterialCardView? = null
    private var titleView: TextView? = null
    private var statusView: TextView? = null
    private var urlInput: EditText? = null
    private var previewStreamUrl: String? = null
    private var previewAudioUrl: String? = null
    private var previewHeaders: Map<String, String> = emptyMap()
    private var playerCardView: MaterialCardView? = null
    private var sourceUrlView: TextView? = null
    private var autoShowFormatsOnNextExtraction = false
    private var previewExtractionInProgress = false
    private var pendingPlayback = false
    private var shimmerOverlay: View? = null
    private var shimmerAnimator: ObjectAnimator? = null
    private var hiddenCaptureRequestedFor=""
    private var hiddenCaptureFinishedFor=""
    private var pendingPreviewError: String? = null
    private var capturedFallbackSheetShownFor = ""
    private var pendingSharedUrl = ""
    private val capturedStreamOptions=mutableListOf<CapturedStreamOption>()
    private var previewVideoFormats: List<com.yausername.youtubedl_android.mapper.VideoFormat> = emptyList()
    private var previewAudioFormats: List<com.yausername.youtubedl_android.mapper.VideoFormat> = emptyList()
    private val previewQualityPrefs by lazy { requireContext().getSharedPreferences("preview_quality", Context.MODE_PRIVATE) }

    private val browserResultLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val selectedUrl = data.getStringExtra(BrowserExtractorActivity.EXTRA_URL).orEmpty()
            if (selectedUrl.isNotBlank()) {
                val mode = data.getStringExtra(BrowserExtractorActivity.EXTRA_MODE) ?: "video"
                val format = data.getStringExtra(BrowserExtractorActivity.EXTRA_FORMAT)
                val options = data.getStringArrayListExtra(BrowserExtractorActivity.EXTRA_OPTIONS)?.toTypedArray() ?: emptyArray()
                (activity as? MainActivity)?.startDownload(selectedUrl, mode, format, options, data.getStringExtra(BrowserExtractorActivity.EXTRA_TITLE))
            }
        }
    }

    private val hiddenBrowserResultLauncher=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        if(!isAdded)return@registerForActivityResult
        val url=currentUrl()
        hiddenCaptureFinishedFor=url
        val raw=if(result.resultCode==android.app.Activity.RESULT_OK) result.data?.getStringArrayListExtra(BrowserExtractorActivity.EXTRA_CAPTURED_ITEMS).orEmpty() else emptyList()
        capturedPageTitle=result.data?.getStringExtra("browser_page_title").orEmpty()
        val capturedThumbnail=result.data?.getStringExtra("browser_page_thumbnail").orEmpty()
        val parsed=raw.mapNotNull{value->runCatching{
            val j=JSONObject(value);val hj=j.optJSONObject("headers")?:JSONObject()
            val hs=hj.keys().asSequence().associateWith{hj.optString(it)}
            CapturedStreamOption(j.getString("url"),j.optString("label","Captured stream"),j.optInt("type",1),j.optString("format","best"),hs)
        }.getOrNull()}.distinctBy { it.url to it.type }
        if(capturedPageTitle.isBlank()) capturedPageTitle=raw.firstOrNull()?.let { runCatching { JSONObject(it).optString("title") }.getOrNull() }.orEmpty()
        if (capturedThumbnail.isNotBlank()) loadPreviewThumbnail(capturedThumbnail, url)
        capturedStreamOptions.clear()
        capturedStreamOptions.addAll(parsed)
        DownloadDiagnostics.write(requireContext(),"BROWSER_CAPTURE_RESULT profile=${PlatformConfig.resolveProfile(url).name} items=${parsed.size}")
        if(parsed.isNotEmpty()){
            val capturedVideo = parsed.filter { it.type == 1 }.sortedWith(
                compareBy<CapturedStreamOption> {
                    val path = runCatching { android.net.Uri.parse(it.url).lastPathSegment.orEmpty().lowercase() }.getOrDefault("")
                    when {
                        path.endsWith(".mp4") || path.endsWith(".m4v") -> 0
                        path.endsWith(".m3u8") || it.url.contains("mpegurl", true) -> 1
                        path.endsWith(".mpd") || it.url.contains("dash+xml", true) -> 2
                        else -> 3
                    }
                }.thenBy { it.label.length }
            ).firstOrNull()
            val isYouTube = PlatformConfig.resolveProfile(url).name == "YouTube"
            // Do not let an audio-only browser sniff overwrite the working video URL
            // and formats already returned by yt-dlp/NewPipe.
            if (capturedVideo != null && (!isYouTube || latestInfo == null)) {
                previewStreamUrl = capturedVideo.url
                previewAudioUrl = null
                previewHeaders = capturedVideo.headers
            }
            val hasPrimaryVideo = !previewStreamUrl.isNullOrBlank()
            if (!isYouTube || capturedVideo != null || hasPrimaryVideo) {
                previewExtractionInProgress=false
                stopShimmer()
            }
            if (capturedPageTitle.isNotBlank() && (titleView?.text.isNullOrBlank() || latestInfo == null)) {
                titleView?.text = cleanPreviewTitle(capturedPageTitle, url)
                titleView?.visibility = View.VISIBLE
            }
            val videoCount = parsed.count { it.type == 1 }
            val audioCount = parsed.count { it.type == 2 }
            DownloadDiagnostics.write(requireContext(),
                "BROWSER_CAPTURE_CLASSIFIED video=$videoCount audio=$audioCount selected=" +
                    if (capturedVideo != null) "video" else if (hasPrimaryVideo) "primary" else "none")
            statusView?.text=when {
                capturedVideo != null -> "المعاينة جاهزة من المتصفح • فيديو: $videoCount • صوت: $audioCount"
                hasPrimaryVideo -> "تم الحفاظ على فيديو المحرك الأساسي • صوت ملتقط: $audioCount"
                else -> "تم التقاط مسارات صوتية فقط • جاري انتظار مسارات الفيديو"
            }
            // YouTube's main extractor supplies the full adaptive quality list. Never
            // open an audio-only browser list over it; let onInfo display the full panel.
            if (autoShowFormatsOnNextExtraction && parsed.isNotEmpty() &&
                (!isYouTube || capturedVideo != null)) {
                autoShowFormatsOnNextExtraction = false
                if (capturedVideo != null) showCapturedDownloadOptions(1)
                else showCapturedDownloadOptions(if (videoCount > 0) 1 else 2)
            }
            if(pendingPlayback && !previewStreamUrl.isNullOrBlank()) {
                openPreviewPlayer(previewStreamUrl!!, previewAudioUrl)
            } else if (previewStreamUrl.isNullOrBlank() && !isYouTube) {
                pendingPlayback = false
            }
        }else{
            previewExtractionInProgress=false
            autoShowFormatsOnNextExtraction = false
            stopShimmer()
            titleView?.text="تعذر العثور على مسار وسائط"
            titleView?.visibility=View.VISIBLE
            statusView?.text="المتصفح المخفي لم يلتقط فيديو أو صوتًا صالحًا من الصفحة."
            if(!pendingPreviewError.isNullOrBlank()) {
                DownloadDiagnostics.write(requireContext(),"BROWSER_CAPTURE_EMPTY after_preview_error=true")
                pendingPlayback = false
                Toast.makeText(requireContext(),pendingPreviewError,Toast.LENGTH_LONG).show()
            } else {
                DownloadDiagnostics.write(requireContext(),"BROWSER_CAPTURE_EMPTY")
            }
            pendingPlayback=false
        }
    }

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
            val shared = pendingSharedUrl.takeIf { it.isNotBlank() }
                ?: activity.intent?.getStringExtra(android.content.Intent.EXTRA_TEXT).orEmpty()
            if (shared.isNotBlank()) setText(normalizeSharedUrl(shared))
            autoShowFormatsOnNextExtraction = shared.isNotBlank()
            pendingSharedUrl = ""
        }
        urlInput = input
        val urlRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        urlRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val clearButton = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            imageTintList = android.content.res.ColorStateList.valueOf(0xFFDCE6F7.toInt())
            background = null
            contentDescription = "مسح الرابط"
            setOnClickListener {
                input.text?.clear()
                stopShimmer()
                latestInfo = null
                lastRequestedUrl = ""
                previewStreamUrl = null
                previewAudioUrl = null
                previewHeaders = emptyMap()
                playerCardView?.visibility = View.GONE
                sourceUrlView?.visibility = View.GONE
                capturedStreamOptions.clear()
                hiddenCaptureRequestedFor=""
                pendingPlayback = false
                titleView?.text = ""
                titleView?.visibility = View.GONE
                statusView?.text = "الصق رابط فيديو لعرض المعاينة والجودات"
                previewImage?.setImageDrawable(null)
                playerView?.visibility = View.GONE
                playerController?.pause()
                playerController?.mute()
            }
        }
        urlRow.addView(clearButton, LinearLayout.LayoutParams(dp(36), dp(40)))
        val okButton = com.google.android.material.button.MaterialButton(context).apply {
            text = "OK"
            minWidth = dp(48)
            minimumWidth = dp(48)
            setPadding(dp(8), 0, dp(8), 0)
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp(10)
            textSize = 12f
            setTextColor(0xFF0B132B.toInt())
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF72EFDD.toInt())
            setOnClickListener { submitUrl(input) }
        }
        urlRow.addView(okButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)).apply {
            marginStart = dp(4)
        })
        urlCard.addView(urlRow, ViewGroup.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(urlCard, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        val status = text(context, "الصق رابط فيديو لعرض المعاينة والجودات", 12f).apply {
            alpha = .82f
            setPadding(dp(4), dp(8), dp(4), dp(6))
        }
        statusView = status
        root.addView(status)

        val previewCard = card(context).apply {
            radius = dp(22).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = 0x66445470
            setCardBackgroundColor(0xFF20283A.toInt())
            isClickable = false
            isFocusable = false
        }
        previewCardView = previewCard
        val previewFrame = FrameLayout(context).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF1F232E.toInt())
                cornerRadius = dp(20).toFloat()
            }
            clipToOutline = true
        }
        val thumb = ImageView(context).apply {
            // Keep the complete thumbnail visible; never zoom into/crop faces.
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "صورة معاينة الفيديو"
            setBackgroundColor(0xFF111722.toInt())
        }
        previewImage = thumb
        previewFrame.addView(thumb, FrameLayout.LayoutParams(-1, -1))

        val shimmer = View(context).apply {
            background = ContextCompat.getDrawable(context, R.drawable.bg_shimmer_card)
            visibility = View.GONE
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        shimmerOverlay = shimmer
        previewFrame.addView(shimmer, FrameLayout.LayoutParams(-1, -1))

        val title = text(context, "", 15f, true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            includeFontPadding = false
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackground(android.graphics.drawable.GradientDrawable().apply {
                setColor(0xB8000000.toInt())
                cornerRadius = dp(11).toFloat()
                setStroke(dp(1), 0x55FFFFFF)
            })
            visibility = View.GONE
        }
        titleView = title
        previewFrame.addView(title, FrameLayout.LayoutParams(
            -1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { setMargins(dp(10), dp(9), dp(10), 0) })

        // Match Share: outlined 42dp icons in a transparent lower-left action row.
        val mediaActions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        val videoButton = ImageView(context).apply {
            setImageResource(R.drawable.ic_share_video)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(9), dp(9), dp(9), dp(9))
            contentDescription = "جودات الفيديو"
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xDD19263F.toInt())
                cornerRadius = dp(13).toFloat()
                setStroke(dp(1), 0xFF41577D.toInt())
            }
            isClickable = true
            isFocusable = true
        }
        mediaActions.addView(videoButton, LinearLayout.LayoutParams(dp(42), dp(42)))
        val audioButton = ImageView(context).apply {
            setImageResource(R.drawable.ic_share_music)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(9), dp(9), dp(9), dp(9))
            contentDescription = "جودات الصوت"
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xDD19263F.toInt())
                cornerRadius = dp(13).toFloat()
                setStroke(dp(1), 0xFF41577D.toInt())
            }
            isClickable = true
            isFocusable = true
        }
        mediaActions.addView(audioButton, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
            marginStart = dp(8)
        })
        previewFrame.addView(mediaActions, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ).apply { setMargins(dp(10), 0, 0, dp(10)) })

        val previewWidthPx = resources.displayMetrics.widthPixels - dp(36)
        val previewHeight = minOf(dp(190), maxOf(dp(136), previewWidthPx * 9 / 16))
        previewCard.addView(previewFrame, ViewGroup.LayoutParams(-1, previewHeight))
        root.addView(previewCard, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
            bottomMargin = dp(8)
        })

        val playerCard = card(context).apply {
            radius = dp(20).toFloat()
            clipToOutline = true
            visibility = View.GONE
            setCardBackgroundColor(0xFF090D16.toInt())
        }
        playerCardView = playerCard
        val player = PlayerView(context).apply {
            useController = true
            setControllerShowTimeoutMs(4500)
            setControllerHideOnTouch(true)
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            setKeepContentOnPlayerReset(true)
            setShutterBackgroundColor(0xFF090D16.toInt())
            setBackgroundColor(0xFF090D16.toInt())
        }
        playerView = player
        val playerColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(player, LinearLayout.LayoutParams(-1, dp(210)))
        }
        playerCard.addView(playerColumn, ViewGroup.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(playerCard, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        })
        playerCard.post {
            if (playerCard.width > 0) {
                val lp = player.layoutParams
                lp.height = (playerCard.width * 9f / 16f).toInt()
                player.layoutParams = lp
            }
        }
        val source = text(context, "", 11f).apply {
            setTextColor(0xFFB9C9E4.toInt())
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
            setOnClickListener {
                val link = currentUrl()
                if (link.isNotBlank()) runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)))
                }.onFailure {
                    val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Source URL", link))
                    Toast.makeText(requireContext(), "تم نسخ رابط المصدر", Toast.LENGTH_SHORT).show()
                }
            }
            setOnLongClickListener {
                val link = currentUrl()
                if (link.isNotBlank()) {
                    val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Source URL", link))
                    Toast.makeText(requireContext(), "تم نسخ رابط المصدر", Toast.LENGTH_SHORT).show()
                }
                true
            }
        }
        sourceUrlView = source
        playerColumn.addView(source, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        previewFrame.setOnClickListener {
            val stream = previewStreamUrl
            if (!stream.isNullOrBlank()) {
                openPreviewPlayer(stream, previewAudioUrl)
            } else {
                pendingPlayback = true
                statusView?.text = if (previewExtractionInProgress) {
                    "جاري تجهيز رابط التشغيل..."
                } else {
                    "بنجهز رابط التشغيل دلوقتي..."
                }
                if (!previewExtractionInProgress) requestPreview(false)
            }
        }

        fun showFormats(initialTab: Int) {
            val info = latestInfo
            if (info != null) {
                showDownloadOptions(info, initialTab, currentUrl())
            } else if (capturedStreamOptions.isNotEmpty()) {
                showCapturedDownloadOptions(initialTab)
            } else {
                requestPreview(false)
                Toast.makeText(context, "جاري استخراج الجودات...", Toast.LENGTH_SHORT).show()
            }
        }
        videoButton.setOnClickListener { showFormats(1) }
        audioButton.setOnClickListener { showFormats(0) }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                pendingPreview?.let(handler::removeCallbacks)
                // While the user is composing a URL, keep the screen minimal:
                // header + URL bar only. Extraction starts only after explicit OK/IME Done.
                showTypingOnlyUi()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        }
        input.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) showTypingOnlyUi()
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO) {
                submitUrl(input)
                true
            } else false
        }
        input.addTextChangedListener(watcher)
        if (input.text.isNotBlank()) input.post { submitUrl(input) }
        return root
    }

    private fun showTypingOnlyUi() {
        // Never leave an audio-only player running behind the URL-entry screen.
        playerController?.pause()
        playerController?.mute()
        statusView?.visibility = View.GONE
        previewCardView?.visibility = View.GONE
        playerCardView?.visibility = View.GONE
        playerView?.visibility = View.GONE
        sourceUrlView?.visibility = View.GONE
        activity?.findViewById<View>(R.id.bottomNavigation)?.visibility = View.GONE
        pendingPreview?.let(handler::removeCallbacks)
        pendingPreview = null
        stopShimmer()
    }

    private fun showExtractionUi() {
        statusView?.visibility = View.VISIBLE
        previewCardView?.visibility = View.VISIBLE
        activity?.findViewById<View>(R.id.bottomNavigation)?.visibility = View.VISIBLE
    }

    private fun normalizeSharedUrl(raw: String): String {
        val trimmed = raw.trim()
        val start = trimmed.indexOf("http", ignoreCase = true)
        val candidate = if (start >= 0) trimmed.substring(start).substringBefore(" ").substringBefore("\n") else trimmed
        return candidate.trim()
    }

    fun acceptSharedUrl(raw: String) {
        val shared = normalizeSharedUrl(raw)
        if (shared.isBlank()) return
        autoShowFormatsOnNextExtraction = true
        val input = urlInput
        if (input == null) { pendingSharedUrl = shared; return }
        input.setText(shared)
        input.post { if (isAdded) submitUrl(input) }
    }

    private fun submitUrl(input: EditText) {
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
        showExtractionUi()
        requestPreview(false)
    }

    private fun startShimmer() {
        val overlay = shimmerOverlay ?: return
        overlay.alpha = 0.25f
        overlay.visibility = View.VISIBLE
        shimmerAnimator?.cancel()
        shimmerAnimator = ObjectAnimator.ofFloat(overlay, View.ALPHA, 0.25f, 0.85f).apply {
            duration = 650
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopShimmer() {
        shimmerAnimator?.cancel()
        shimmerAnimator = null
        shimmerOverlay?.apply {
            alpha = 0f
            visibility = View.GONE
        }
    }

    private fun openPreviewPlayer(videoUrl: String, audioUrl: String?) {
        val player = playerView ?: return
        // The previous flow hid PlayerView during extraction and never made it visible again.
        playerCardView?.visibility = View.VISIBLE
        player.visibility = View.VISIBLE
        playerCardView?.bringToFront()
        playerCardView?.requestLayout()
        sourceUrlView?.apply { text = "رابط المصدر: ${currentUrl()}"; visibility = View.VISIBLE }
        if (playerController == null) playerController = PreviewPlayerController(requireContext()) { showPreviewSettings() }
        playerController?.attach(player)
        playerController?.loadStream(videoUrl, audioUrl, previewHeaders)
        pendingPlayback = false
    }

    private fun preferredPreviewHeight(): Int =
        previewQualityPrefs.getInt("max_height", 0).coerceAtLeast(0)

    private fun showPreviewSettings() {
        val items = arrayOf(
            "جودة الفيديو",
            "مسار الصوت",
            "سرعة التشغيل"
        )
        android.app.AlertDialog.Builder(requireContext())
            .setTitle("إعدادات المشغل")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showPreviewQualityPicker()
                    1 -> showPreviewAudioPicker()
                    2 -> showPreviewSpeedPicker()
                }
            }
            .show()
    }

    private fun showPreviewAudioPicker() {
        val choices = mutableListOf<Pair<String, String?>>()
        choices += "أفضل مسار صوت تلقائي" to null
        previewAudioFormats.forEach { format ->
            val label = format.abr.takeIf { it > 0 }?.let { "${it.toInt()} kbps" }
                ?: format.formatNote ?: format.format ?: "مسار صوت"
            choices += label to format.url
        }
        capturedStreamOptions.filter { it.type == 2 }.forEach {
            choices += (it.label.ifBlank { "صوت ملتقط من المتصفح" }) to it.url
        }
        if (choices.size == 1) {
            Toast.makeText(requireContext(), "لا توجد مسارات صوت إضافية لهذا الفيديو", Toast.LENGTH_SHORT).show()
            return
        }
        android.app.AlertDialog.Builder(requireContext())
            .setTitle("اختيار مسار الصوت")
            .setItems(choices.map { it.first }.toTypedArray()) { _, index ->
                val selected = choices[index].second
                previewAudioUrl = selected ?: latestInfo?.let { info ->
                    info.formats.orEmpty().filter {
                        !it.url.isNullOrBlank() && it.vcodec?.contains("none", true) == true && !it.acodec.isNullOrBlank()
                    }.maxByOrNull { it.abr }?.url
                }
                val video = previewStreamUrl
                if (!video.isNullOrBlank() && playerCardView?.visibility == View.VISIBLE) {
                    openPreviewPlayer(video, previewAudioUrl)
                }
            }
            .show()
    }

    private fun showPreviewSpeedPicker() {
        val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val labels = speeds.map { "${it}x" }.toTypedArray()
        android.app.AlertDialog.Builder(requireContext())
            .setTitle("سرعة التشغيل")
            .setItems(labels) { _, index -> playerController?.setPlaybackSpeed(speeds[index]) }
            .show()
    }

    private fun showPreviewQualityPicker() {
        val available = previewVideoFormats.map { it.height }.filter { it > 0 }.distinct().sortedDescending()
        if (available.isEmpty()) {
            Toast.makeText(requireContext(), "جودات المعاينة غير متاحة لهذا المصدر", Toast.LENGTH_SHORT).show()
            return
        }
        val choices = listOf("تلقائي (أعلى جودة)") + available.map { "${it}p" }
        val current = preferredPreviewHeight()
        val checked = if (current <= 0) 0 else (available.indexOf(current).takeIf { it >= 0 } ?: -1) + 1
        android.app.AlertDialog.Builder(requireContext())
            .setTitle("اختيار جودة المعاينة")
            .setSingleChoiceItems(choices.toTypedArray(), checked) { dialog, which ->
                val selectedHeight = if (which == 0) 0 else available[which - 1]
                previewQualityPrefs.edit().putInt("max_height", selectedHeight).apply()
                    val info = latestInfo
                if (info != null) {
                    val streams = resolvePreviewStreams(info, selectedHeight)
                    previewStreamUrl = streams.first
                    previewAudioUrl = streams.second
                    if (!previewStreamUrl.isNullOrBlank() && playerCardView?.visibility == View.VISIBLE) {
                        openPreviewPlayer(previewStreamUrl!!, previewAudioUrl)
                    }
                }
                dialog.dismiss()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun resolvePreviewStreams(info: VideoInfo, maxHeight: Int = preferredPreviewHeight()): Pair<String?, String?> {
        val formats = info.formats.orEmpty()
        val allVideos = formats.asSequence()
            .filter { !it.url.isNullOrBlank() && it.vcodec?.contains("none", true) != true }
            .sortedWith(compareByDescending<com.yausername.youtubedl_android.mapper.VideoFormat> { it.height }
                .thenByDescending { it.tbr }).toList()
        val video = if (maxHeight <= 0) allVideos.firstOrNull() else {
            allVideos.firstOrNull { it.height == maxHeight }
                ?: allVideos.filter { it.height in 1..maxHeight }.maxWithOrNull(
                    compareBy<com.yausername.youtubedl_android.mapper.VideoFormat> { it.height }.thenBy { it.tbr }
                )
                ?: allVideos.minWithOrNull(
                    compareBy<com.yausername.youtubedl_android.mapper.VideoFormat> { kotlin.math.abs(it.height - maxHeight) }
                        .thenBy { if (it.height <= maxHeight) 0 else 1 }
                )
        }
        if (video != null) {
            val hasAudio = !video.acodec.isNullOrBlank() && video.acodec?.contains("none", true) != true
            if (hasAudio) return video.url to null
            val audio = formats.asSequence()
                .filter { !it.url.isNullOrBlank() && it.vcodec?.contains("none", true) == true && !it.acodec.isNullOrBlank() }
                .sortedByDescending { it.abr }
                .firstOrNull()
            return video.url to audio?.url
        }
        val fallback = info.url?.takeIf { it.startsWith("http", true) }
        return fallback to null
    }

    private fun youtubeVideoId(sourceUrl: String): String? = runCatching {
        val uri = android.net.Uri.parse(sourceUrl)
        val host = uri.host.orEmpty().lowercase()
        val parts = uri.pathSegments
        val id = when {
            host == "youtu.be" -> uri.lastPathSegment
            !uri.getQueryParameter("v").isNullOrBlank() -> uri.getQueryParameter("v")
            else -> {
                val marker = parts.indexOfFirst { it.equals("shorts", true) || it.equals("embed", true) || it.equals("live", true) }
                if (marker >= 0) parts.getOrNull(marker + 1) else null
            }
        }
        id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{6,}")) }
    }.getOrNull()

    private fun loadPreviewThumbnail(extractedUrl: String?, sourceUrl: String) {
        val image = previewImage ?: return
        val id = youtubeVideoId(sourceUrl)
        val youtubeThumbs = if (id == null) emptyList() else listOf(
            "https://i.ytimg.com/vi/" + id + "/maxresdefault.jpg",
            "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg"
        )
        val candidates = (youtubeThumbs + listOfNotNull(extractedUrl?.takeIf { it.startsWith("http") })).distinct()
        image.setImageResource(android.R.drawable.ic_menu_gallery)
        if (candidates.isEmpty()) return
        fun tryLoad(index: Int) {
            image.load(candidates[index]) {
                crossfade(false)
                placeholder(android.R.drawable.ic_menu_gallery)
                error(android.R.drawable.ic_menu_report_image)
                listener(onError = { _, _ ->
                    if (index + 1 < candidates.size && image === previewImage) tryLoad(index + 1)
                })
            }
        }
        tryLoad(0)
    }

    private fun cleanPreviewTitle(raw: String, sourceUrl: String): String {
        val cleaned = raw
            .replace(Regex("\\s*\\(@[^)]*\\)"), "")
            .replace(Regex("\\s*موجود على\\s*Threads\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*on Threads\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*[|•-]\\s*Threads\\s*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isNotBlank() && !cleaned.contains("@")) return cleaned
        return "فيديو من ${PlatformConfig.resolveProfile(sourceUrl).name}"
    }

    private fun showCapturedDownloadOptions(initialTab: Int) {
        val url=currentUrl()
        val profile=PlatformConfig.resolveProfile(url)
        com.aboadam.downloader.ui.DownloadOptionsBottomSheet.show(
            requireContext(),
            cleanPreviewTitle(capturedPageTitle, url),
            "",
            "/Download/AboAdamDownloader",
            emptyList(),
            emptyList(),
            initialTab,
            url,
            capturedStreamOptions.toList()
        ) { selectedUrl, format, mode, options ->
            (activity as? MainActivity)?.startDownload(selectedUrl, mode, format, options, cleanPreviewTitle(capturedPageTitle, url))
        }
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
            initialTab,
            url,
            if (PlatformConfig.resolveProfile(url).name.equals("YouTube", ignoreCase = true)) emptyList() else capturedStreamOptions.toList()
        ) { selectedUrl, format, mode, options ->
            (activity as? MainActivity)?.startDownload(selectedUrl, mode, format, options, info.title)
        }
    }

    private fun currentUrl(): String = urlInput?.text?.toString()?.trim().orEmpty()

    private fun requestPreview(showSheet: Boolean) {
        val url = currentUrl()
        if (url.isBlank()) return
        if(hiddenCaptureFinishedFor==url && capturedStreamOptions.isEmpty()) {
            hiddenCaptureRequestedFor = ""
            hiddenCaptureFinishedFor = ""
        }
        if(hiddenCaptureRequestedFor!=url){
            hiddenCaptureRequestedFor=url
            hiddenCaptureFinishedFor=""
            pendingPreviewError=null
            capturedFallbackSheetShownFor=""
            capturedStreamOptions.clear()
            val capture=Intent(requireContext(),BrowserExtractorActivity::class.java)
                .putExtra(BrowserExtractorActivity.EXTRA_START_URL,url)
                .putExtra(BrowserExtractorActivity.EXTRA_HIDDEN_CAPTURE,true)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            hiddenBrowserResultLauncher.launch(capture)
        }
        if (url == lastRequestedUrl && latestInfo != null) {
            if (showSheet) latestInfo?.let { info ->
                showDownloadOptions(info, 1, url)
            }
            return
        }
        lastRequestedUrl = url
        latestInfo = null
        previewStreamUrl = null
        previewAudioUrl = null
        previewExtractionInProgress = true
        titleView?.text = "جاري استخراج عنوان وصورة الفيديو..."
        titleView?.visibility = View.VISIBLE
        statusView?.text = "جاري جلب بيانات الفيديو والصيغ"
        startShimmer()
        previewCardView?.visibility = View.VISIBLE
        statusView?.visibility = View.VISIBLE
        activity?.findViewById<View>(R.id.bottomNavigation)?.visibility = View.VISIBLE
        playerController?.pause()
        playerController?.mute()
        playerCardView?.visibility = View.GONE
        playerView?.visibility = View.GONE
        val profile = PlatformConfig.resolveProfile(url)
        val browserFirst = profile.name == "Threads" || profile.name == "TikTok"
        if (browserFirst) {
            // These platform URLs are not reliably supported by the bundled yt-dlp build.
            // Wait for hidden Cast-style browser capture instead of failing on the page URL.
            DownloadDiagnostics.write(requireContext(),
                "PREVIEW_ROUTE browser-first profile=" + profile.name + " reason=platform_page_extractor_unavailable")
            statusView?.text = "جاري التقاط رابط التشغيل من المتصفح المخفي..."
            return
        }
        val host = activity as? MainActivity ?: return
        host.previewFormats(url, showSheet = false, onInfo = { info ->
            stopShimmer()
            if (!isAdded) return@previewFormats
            latestInfo = info
            previewExtractionInProgress = false
            previewVideoFormats = info.formats.orEmpty().filter {
                !it.url.isNullOrBlank() && it.vcodec?.contains("none", true) != true &&
                    (it.height > 0 || !it.vcodec.isNullOrBlank())
            }.sortedWith(compareByDescending<com.yausername.youtubedl_android.mapper.VideoFormat> { it.height }
                .thenByDescending { it.tbr })
            previewAudioFormats = info.formats.orEmpty().filter {
                !it.url.isNullOrBlank() && it.vcodec?.contains("none", true) == true && !it.acodec.isNullOrBlank()
            }.sortedByDescending { it.abr }
            val streams = resolvePreviewStreams(info, preferredPreviewHeight())
            previewStreamUrl = streams.first
            previewAudioUrl = streams.second
            previewHeaders = emptyMap()
            capturedPageTitle = info.title.orEmpty()
            titleView?.text = cleanPreviewTitle(info.title.orEmpty(), url)
            titleView?.visibility = View.VISIBLE
            statusView?.text = if (previewStreamUrl != null) "تم العثور على ${info.formats.orEmpty().size} صيغة • اضغط على البطاقة للتشغيل" else "تم استخراج البيانات، لكن المصدر لم يوفر رابط معاينة مباشر."
            loadPreviewThumbnail(info.thumbnail, url)
            // Playback starts only after the user taps the preview card, never during extraction.
            playerView?.visibility = View.GONE
            if (pendingPlayback && previewStreamUrl != null) openPreviewPlayer(previewStreamUrl!!, previewAudioUrl)
            if (showSheet || autoShowFormatsOnNextExtraction) {
                autoShowFormatsOnNextExtraction = false
                showDownloadOptions(info, 1, url)
            }
        }, onError = { message ->
            pendingPreviewError=message
            // Preserve pendingPlayback until the browser fallback returns.
            if(hiddenCaptureFinishedFor!=url){
                // Keep a user's play request alive until the hidden browser fallback completes.
                previewExtractionInProgress=true
                statusView?.text="المحرك الأول لم يتعرف على المصدر؛ بننتظر التقاط المتصفح المخفي..."
            }else if(capturedStreamOptions.isNotEmpty()){
                previewExtractionInProgress=false
                stopShimmer()
                previewStreamUrl=capturedStreamOptions.firstOrNull{it.type==1}?.url
                previewAudioUrl=capturedStreamOptions.firstOrNull{it.type==2}?.url
                previewHeaders=(capturedStreamOptions.firstOrNull{it.type==1}?.headers ?: emptyMap()) +
                    (capturedStreamOptions.firstOrNull{it.type==2}?.headers ?: emptyMap())
                titleView?.text = cleanPreviewTitle(capturedPageTitle, url)
                titleView?.visibility = View.VISIBLE
                statusView?.text="المحرك الأساسي لم يتعرف على الرابط، لكن تم تجهيز المعاينة من المسار المباشر."
                if(pendingPlayback && !previewStreamUrl.isNullOrBlank()) openPreviewPlayer(previewStreamUrl!!, previewAudioUrl)
            }else{
                previewExtractionInProgress=false
                stopShimmer()
                statusView?.text="لم تنجح الطريقة الأولى؛ جاري إظهار بديل المتصفح إن توفر."
                titleView?.text="جاري محاولة المعاينة البديلة"
                // Avoid reporting a terminal failure while browser capture is still in progress.
                if (hiddenCaptureFinishedFor == url && isAdded) {
                    pendingPlayback = false
                    Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
                }
            }
        })
    }

    override fun onPause() {
        // Mute synchronously as well as pausing, so no hidden preview audio leaks.
        playerController?.pause()
        playerController?.mute()
        super.onPause()
    }

    override fun onDestroyView() {
        pendingPreview?.let(handler::removeCallbacks)
        pendingPreview = null
        shimmerAnimator?.cancel()
        shimmerAnimator = null
        playerController?.release()
        playerController = null
        playerView = null
        playerCardView = null
        previewVideoFormats = emptyList()
        previewAudioFormats = emptyList()
        sourceUrlView = null
        previewHeaders = emptyMap()
        previewImage = null
        previewCardView = null
        titleView = null
        statusView = null
        urlInput = null
        previewStreamUrl = null
        shimmerOverlay = null
        activity?.findViewById<View>(R.id.bottomNavigation)?.visibility = View.VISIBLE
        super.onDestroyView()
    }
}
