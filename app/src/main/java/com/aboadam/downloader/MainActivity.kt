package com.aboadam.downloader

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.graphics.BitmapFactory
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var pager: ViewPager2
    private var pendingUrl: String? = null
    private var pendingMode = MODE_VIDEO
    private var pendingFormat: String? = null
    private var pendingExtraOptions: Array<String> = emptyArray()
    private var pendingDownloadTitle: String? = null
    private var pendingUpdateInfo: UpdateInfo? = null
    private val executor = Executors.newSingleThreadExecutor()

    private val updateNotificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val update = pendingUpdateInfo
        pendingUpdateInfo = null
        if (granted && update != null) enqueueAppUpdate(update)
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(this, "قد لا يظهر إشعار تقدم التحميل.", Toast.LENGTH_LONG).show()
        pendingUrl?.let { enqueueDownload(it, pendingMode, pendingFormat, pendingExtraOptions, pendingDownloadTitle) }
        pendingUrl = null
        pendingExtraOptions = emptyArray()
        pendingDownloadTitle = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        handleUpdateInstallIntent(intent)
        findViewById<TextView>(R.id.tvBrandTitle).text = formatBrandTitle(this)
        findViewById<TextView>(R.id.tvAboAdam).visibility = View.GONE
        pager = findViewById(R.id.viewPager)
        pager.adapter = TabsAdapter(this)
        pager.offscreenPageLimit = 2
        val nav = findViewById<BottomNavigationView>(R.id.bottomNavigation)
        nav.menu.add(0, TAB_HOME, 0, "الرئيسية").setIcon(R.drawable.ic_nav_home)
        nav.menu.add(0, TAB_DOWNLOADS, 1, "التحميلات").setIcon(R.drawable.ic_nav_downloads)
        nav.menu.add(0, TAB_SETTINGS, 2, "الإعدادات").setIcon(R.drawable.ic_nav_settings)
        nav.setOnItemSelectedListener { item ->
            pager.currentItem = when (item.itemId) {
                TAB_DOWNLOADS -> 1
                TAB_SETTINGS -> 2
                else -> 0
            }
            true
        }
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                nav.menu.findItem(intArrayOf(TAB_HOME, TAB_DOWNLOADS, TAB_SETTINGS)[position])?.isChecked = true
            }
        })
        nav.selectedItemId = TAB_HOME
        autoUpdateEngineIfDue()
        checkForAppUpdate(showUpToDate = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateInstallIntent(intent)
        val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.toString()
        if (!shared.isNullOrBlank()) {
            pager.currentItem = 0
            pager.post {
                (supportFragmentManager.findFragmentByTag("f0") as? MaterialHomeFragment)?.acceptSharedUrl(shared)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences(UpdateDownloadWorker.PREFS, Context.MODE_PRIVATE)
        val targetCode = prefs.getLong(UpdateDownloadWorker.KEY_PENDING_VERSION_CODE, 0L)
        if (targetCode > 0L) {
            val installed = packageManager.getPackageInfo(packageName, 0)
            val installedCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
            if (installedCode >= targetCode) {
                NotificationManagerCompat.from(this).cancel(UpdateDownloadWorker.NOTIFICATION_READY)
                prefs.edit().remove(UpdateDownloadWorker.KEY_PENDING_VERSION_CODE)
                    .remove(UpdateDownloadWorker.KEY_PENDING_VERSION_NAME).apply()
                File(cacheDir, "updates/aboadam-update.apk").delete()
            }
        }
    }

    private fun handleUpdateInstallIntent(source: Intent?) {
        val path = source?.getStringExtra(UpdateDownloadWorker.EXTRA_INSTALL_PATH) ?: return
        val apk = File(path)
        if (!apk.isFile || apk.length() == 0L) {
            DownloadDiagnostics.write(applicationContext, "APP_UPDATE_INSTALL missing APK path=$path")
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")))
                return
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
            val install = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                clipData = android.content.ClipData.newUri(contentResolver, apk.name, uri)
            }
            startActivity(install)
        } catch (e: Exception) {
            DownloadDiagnostics.write(applicationContext, "APP_UPDATE_INSTALL_FAILED ${e.stackTraceToString()}")
        }
    }

    private var appUpdateCheckRunning = false
    private var appUpdateDialogVersion: String? = null

    fun checkForAppUpdate(showUpToDate: Boolean = false) {
        if (appUpdateCheckRunning || isFinishing || isDestroyed) return
        appUpdateCheckRunning = true
        lifecycleScope.launch {
            val current = packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
            val update = AutoUpdater(this@MainActivity).checkForUpdates(current)
            appUpdateCheckRunning = false
            if (isFinishing || isDestroyed) return@launch
            if (update != null) requestAppUpdate(update)
            else if (showUpToDate) AlertDialog.Builder(this@MainActivity)
                .setTitle("البحث عن تحديثات")
                .setMessage("الإصدار الحالي: $current\\nلا يوجد إصدار أحدث متاح حاليًا.")
                .setPositiveButton("حسنًا", null).show()
        }
    }

    fun requestAppUpdate(update: UpdateInfo) {
        if (appUpdateDialogVersion == update.latestVersion || isFinishing || isDestroyed) return
        appUpdateDialogVersion = update.latestVersion
        AlertDialog.Builder(this)
            .setTitle("يتوفر تحديث جديد")
            .setMessage("الإصدار الحالي: ${update.currentVersion}\\nالإصدار الجديد: ${update.latestVersion}\\n\\n${update.changelog.take(700)}\\n\\nهل تريد تنزيل التحديث الآن؟")
            .setPositiveButton("موافق") { _, _ ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    pendingUpdateInfo = update
                    updateNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else enqueueAppUpdate(update)
            }
            .setNegativeButton("لاحقًا", null).show()
    }

    private fun enqueueAppUpdate(update: UpdateInfo) {
        val request = OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
            .setInputData(Data.Builder()
                .putString(UpdateDownloadWorker.KEY_URL, update.apkDownloadUrl)
                .putString(UpdateDownloadWorker.KEY_VERSION, update.latestVersion)
                .build())
            .addTag(UpdateDownloadWorker.TAG_UPDATE)
            .build()
        WorkManager.getInstance(this).enqueueUniqueWork(
            "aboadam_app_update", ExistingWorkPolicy.KEEP, request
        )
    }

    fun previewFormats(
        url: String,
        showSheet: Boolean = true,
        onError: ((String) -> Unit)? = null,
        onInfo: ((com.yausername.youtubedl_android.mapper.VideoInfo) -> Unit)? = null
    ) {
        if (showSheet) Toast.makeText(this, "جاري استخراج بيانات الفيديو والصيغ...", Toast.LENGTH_SHORT).show()
        executor.execute {
            try {
                val context = applicationContext
                YoutubeDL.getInstance().init(context)
                val headers = getSharedPreferences("downloader_private_settings", MODE_PRIVATE)
                    .getString("http_headers", "").orEmpty()
                DownloadDiagnostics.write(context, "PREVIEW_EXTRACTOR begin profile=${PlatformConfig.resolveProfile(url).name}")
                var info: com.yausername.youtubedl_android.mapper.VideoInfo? = null
                var lastError: Exception? = null
                // A transient closed-process-stream error can occur while the embedded engine
                // is starting or refreshing. Recreate the request and retry once.
                for (attempt in 0 until 2) {
                    if (info != null) break
                    try {
                        val retryRequest = com.yausername.youtubedl_android.YoutubeDLRequest(url)
                        PlatformConfig.applyTo(retryRequest, url, context, includeDownloadDefaults = false)
                        headers.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && it.contains(':') }
                            .forEach { retryRequest.addOption("--add-headers", it) }
                        DownloadDiagnostics.write(context, "PREVIEW_EXTRACTOR attempt=${attempt + 1}")
                        info = YoutubeDL.getInstance().getInfo(retryRequest)
                    } catch (failure: Exception) {
                        lastError = failure
                        val message = failure.message.orEmpty()
                        DownloadDiagnostics.write(context, "PREVIEW_EXTRACTOR attempt=${attempt + 1} failed=${failure.javaClass.simpleName}: $message")
                        // Retry only a transient embedded-process stream failure. Repeating
                        // a deterministic missing-impersonation error cannot make TikTok work.
                        val transientClosedStream = message.contains("closed file", ignoreCase = true)
                        if (attempt == 0 && transientClosedStream) {
                            Thread.sleep(500)
                        } else {
                            break
                        }
                    }
                }
                val extractedInfo = info ?: throw (lastError ?: IllegalStateException("تعذر استخراج بيانات الفيديو"))
                val videoFormatCount = extractedInfo.formats.orEmpty().count {
                    !it.url.isNullOrBlank() && it.vcodec?.contains("none", true) != true &&
                        (it.height > 0 || !it.vcodec.isNullOrBlank())
                }
                val audioFormatCount = extractedInfo.formats.orEmpty().count {
                    !it.url.isNullOrBlank() && it.vcodec?.contains("none", true) == true &&
                        !it.acodec.isNullOrBlank()
                }
                val playableFormats = videoFormatCount + audioFormatCount
                DownloadDiagnostics.write(context,
                    "PREVIEW_EXTRACTOR success title=${extractedInfo.title} formats=${extractedInfo.formats?.size ?: 0} video=$videoFormatCount audio=$audioFormatCount playable=$playableFormats")
                if (playableFormats == 0) {
                    throw IllegalStateException("يوتيوب أعاد صور المعاينة فقط دون صيغ صوت أو فيديو. جرّب تسجيل الدخول عبر cookies.txt من إعدادات الوصول، ثم أعد المحاولة.")
                }
                runOnUiThread {
                    onInfo?.invoke(extractedInfo)
                    if (showSheet) FormatPreviewSheet.show(this, extractedInfo) { format, mode -> startDownload(url, mode, format) }
                }
            } catch (e: Exception) {
                DownloadDiagnostics.write(applicationContext, "PREVIEW FAILED ${e.stackTraceToString()}")
                runOnUiThread {
                    val rawMessage = e.message.orEmpty()
                    val missingImpersonation = rawMessage.contains("no impersonate target", ignoreCase = true) ||
                        rawMessage.contains("attempting impersonation", ignoreCase = true)
                    val message = if (missingImpersonation) {
                        "TikTok يحتاج دعم محاكاة المتصفح (curl_cffi)، وهو غير موجود في محرك yt-dlp المدمج حاليًا. تحديث yt-dlp وحده لا يضيف هذه المكتبة. جرّب استيراد cookies.txt أو افتح الرابط في المتصفح."
                    } else {
                        "تعذر جلب الصيغ: $rawMessage"
                    }
                    DownloadDiagnostics.write(applicationContext, "PREVIEW_CLASSIFIED_ERROR " + if (missingImpersonation) "MISSING_IMPERSONATION_BACKEND" else "GENERAL")
                    onError?.invoke(message)
                    if (onError == null) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun startDownload(url: String, mode: String, format: String? = null, extraOptions: Array<String> = emptyArray(), downloadTitle: String? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingUrl = url
            pendingMode = mode
            pendingFormat = format
            pendingExtraOptions = extraOptions
            pendingDownloadTitle = downloadTitle
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else enqueueDownload(url, mode, format, extraOptions, downloadTitle)
    }

    private fun enqueueDownload(url: String, mode: String, format: String?, extraOptions: Array<String> = emptyArray(), downloadTitle: String? = null) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(Data.Builder().putString(DownloadWorker.KEY_URL, url)
                                .putString(DownloadWorker.KEY_MODE, mode).putString(DownloadWorker.KEY_FORMAT, format)
                .putString(DownloadWorker.KEY_TITLE, downloadTitle)
                .putStringArray(DownloadWorker.KEY_EXTRA_OPTIONS, extraOptions.map { it as String? }.toTypedArray()).build())
            .addTag(DownloadWorker.TAG_DOWNLOAD)
            .build()
        WorkManager.getInstance(this).enqueue(request)
        pager.currentItem = 1
        findViewById<BottomNavigationView>(R.id.bottomNavigation).selectedItemId = TAB_DOWNLOADS
        Toast.makeText(this, "تمت إضافة التحميل إلى القائمة", Toast.LENGTH_SHORT).show()
        WorkManager.getInstance(this).getWorkInfoByIdLiveData(request.id).observe(this) { info ->
            when (info?.state) {
                WorkInfo.State.SUCCEEDED -> Toast.makeText(this, "اكتمل التحميل والحفظ بنجاح", Toast.LENGTH_LONG).show()
                WorkInfo.State.FAILED -> Toast.makeText(this, "فشل التحميل؛ راجع سجل التشخيص", Toast.LENGTH_LONG).show()
                else -> Unit
            }
        }
    }

    fun cancelDownload(id: String) {
        runCatching { WorkManager.getInstance(this).cancelWorkById(java.util.UUID.fromString(id)) }
        Toast.makeText(this, "تم طلب إلغاء التحميل", Toast.LENGTH_SHORT).show()
    }

    fun openFile(uri: String, mime: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(uri), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "لا يوجد تطبيق مناسب لفتح الملف", Toast.LENGTH_LONG).show()
        }
    }

    fun showAccessSettings() {
        val prefs = getSharedPreferences("downloader_private_settings", MODE_PRIVATE)
        val cookies = EditText(this).apply {
            minLines = 5; maxLines = 9
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            hint = "Netscape cookies.txt"
            setText(CookiesManager.read(this@MainActivity)?.readText().orEmpty())
        }
        val headers = EditText(this).apply {
            minLines = 3; maxLines = 5
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            hint = "Referer: https://example.com"
            setText(prefs.getString("http_headers", "").orEmpty())
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(32, 8, 32, 8)
            addView(TextView(this@MainActivity).apply { text = "Cookies بصيغة Netscape" })
            addView(cookies)
            addView(TextView(this@MainActivity).apply { text = "HTTP Headers" })
            addView(headers)
        }
        AlertDialog.Builder(this).setTitle("إعدادات الوصول")
            .setMessage("تُحفظ ملفات cookies.txt محليًا في مساحة noBackupFilesDir الخاصة بالتطبيق.")
            .setView(panel).setPositiveButton("حفظ") { _, _ ->
                runCatching {
                    CookiesManager.write(this, cookies.text.toString())
                    prefs.edit().putString("http_headers", headers.text.toString()).apply()
                    Toast.makeText(this, "تم الحفظ", Toast.LENGTH_SHORT).show()
                }.onFailure { Toast.makeText(this, it.message, Toast.LENGTH_LONG).show() }
            }.setNegativeButton("إلغاء", null).show()
    }

    private fun autoUpdateEngineIfDue() {
        val prefs = getSharedPreferences("engine_auto_update", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastCheck = prefs.getLong("last_check_ms", 0L)
        // Check automatically on app launch, at most once every 12 hours to avoid
        // repeated downloads/network traffic when the user opens the app many times.
        if (now - lastCheck < 12L * 60L * 60L * 1000L) return
        prefs.edit().putLong("last_check_ms", now).apply()
        executor.execute {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                com.yausername.ffmpeg.FFmpeg.getInstance().init(applicationContext)
                val before = EngineVersionHelper.get(applicationContext)
                DownloadDiagnostics.write(applicationContext, "ENGINE_AUTO_UPDATE begin version=$before")
                val status = YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
                val after = EngineVersionHelper.get(applicationContext)
                DownloadDiagnostics.write(applicationContext, "ENGINE_AUTO_UPDATE result=$status before=$before after=$after")
            } catch (e: Exception) {
                // Allow the next app launch to retry after a transient network failure.
                prefs.edit().remove("last_check_ms").apply()
                DownloadDiagnostics.write(applicationContext, "ENGINE_AUTO_UPDATE FAILED ${e.stackTraceToString()}")
            }
        }
    }

    fun showDiagnostics() {
        val view = TextView(this).apply {
            text = DownloadDiagnostics.read(this@MainActivity); textSize = 11f
            setTextIsSelectable(true); setPadding(24, 16, 24, 16)
        }
        AlertDialog.Builder(this).setTitle("سجل التشخيص").setView(android.widget.ScrollView(this).apply { addView(view) })
            .setPositiveButton("نسخ") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("AboAdam diagnostics", view.text))
            }.setNeutralButton("مسح") { _, _ -> DownloadDiagnostics.clear(this) }
            .setNegativeButton("إغلاق", null).show()
    }

    private class TabsAdapter(activity: AppCompatActivity) : FragmentStateAdapter(activity) {
        override fun getItemCount() = 3
        override fun createFragment(position: Int): Fragment = when (position) {
            1 -> MaterialDownloadsFragment()
            2 -> SettingsFragment()
            else -> MaterialHomeFragment()
        }
    }

    companion object {
        const val MODE_VIDEO = "video"
        const val MODE_MP3 = "mp3"
        const val TAB_HOME = 101
        const val TAB_DOWNLOADS = 102
        const val TAB_SETTINGS = 103
    }
}

fun formatBrandTitle(context: Context): SpannableString {
    val first = "Abo Adam "
    val second = "Downloader"
    val full = first + second
    return SpannableString(full).apply {
        setSpan(ForegroundColorSpan(ContextCompat.getColor(context, R.color.brand_red)),
            0, first.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(ContextCompat.getColor(context, R.color.brand_white)),
            first.length, full.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

private fun page(context: Context, title: String): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(20, 20, 20, 16)
    setBackgroundColor(android.graphics.Color.TRANSPARENT)
    if (title.isNotBlank()) addView(TextView(context).apply {
        text = title
        textSize = 22f
        setTextColor(ContextCompat.getColor(context, R.color.brand_white))
        gravity = Gravity.CENTER_VERTICAL
    })
}

class HomeFragment : Fragment() {
    private var previewController: PreviewPlayerController? = null
    private var previewPlayerView: androidx.media3.ui.PlayerView? = null

    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val activity = requireActivity() as MainActivity
        val root = page(requireContext(), "")
        val previewCard = com.google.android.material.card.MaterialCardView(requireContext()).apply {
            radius = 22f
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.surface_card))
            strokeWidth = 0
            visibility = View.GONE
        }
        val previewContent = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 12, 12, 12)
        }
        val previewThumb = android.widget.ImageView(requireContext()).apply {
            layoutParams = LinearLayout.LayoutParams(-1, (164 * resources.displayMetrics.density).toInt())
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.chip_dark))
        }
        val previewTitle = TextView(requireContext()).apply {
            textSize = 15f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.brand_white))
            maxLines = 2
            setPadding(2, 8, 2, 4)
        }
        val previewDuration = TextView(requireContext()).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_muted))
        }
        val playerView = androidx.media3.ui.PlayerView(requireContext()).apply {
            layoutParams = LinearLayout.LayoutParams(-1, (190 * resources.displayMetrics.density).toInt())
            useController = true
            setShowBuffering(androidx.media3.ui.PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            visibility = View.GONE
        }
        previewPlayerView = playerView
        previewContent.addView(previewThumb)
        previewContent.addView(previewTitle)
        previewContent.addView(previewDuration)
        previewContent.addView(playerView)
        previewCard.addView(previewContent)
        root.addView(previewCard, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (14 * resources.displayMetrics.density).toInt()
        })
        val url = EditText(requireContext()).apply {
            hint = "الصق رابط الفيديو هنا"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            val shared = activity.intent?.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) setText(shared.trim())
        }
        val urlCard = com.google.android.material.card.MaterialCardView(requireContext()).apply {
            radius = 28f
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.surface_card))
            strokeWidth = 0
            addView(url, android.widget.FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        url.setPadding(18, 18, 18, 18)
        url.setTextColor(ContextCompat.getColor(requireContext(), R.color.brand_white))
        url.setHintTextColor(ContextCompat.getColor(requireContext(), R.color.text_muted))
        root.addView(urlCard, 0, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(TextView(requireContext()).apply {
            text = "الصق رابط الفيديو أو الصوت، ثم اعرض الصيغ الحقيقية قبل التنزيل."
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_muted))
            setPadding(4, 14, 4, 10)
        })
        root.addView(MaterialButton(requireContext()).apply {
            text = "معاينة الفيديو واختيار الجودة"
            setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.brand_red))
            setTextColor(ContextCompat.getColor(requireContext(), R.color.brand_white))
            setOnClickListener {
                val value = url.text.toString().trim()
                if (value.isBlank()) Toast.makeText(context, "أدخل رابطًا أولًا", Toast.LENGTH_SHORT).show()
                else {
                    previewCard.visibility = View.VISIBLE
                    previewTitle.text = "جاري استخراج المعاينة..."
                    previewDuration.text = ""
                    activity.previewFormats(value) { info ->
                        if (!isAdded) return@previewFormats
                        previewTitle.text = info.title.orEmpty().ifBlank { "معاينة الفيديو" }
                        previewDuration.text = info.duration?.let { "المدة: ${it}s" }.orEmpty()
                        // Extract title, thumbnail and formats only; never autoplay a preview stream.
                        playerView.visibility = View.GONE
                        val thumbnailUrl = info.thumbnail
                        if (!thumbnailUrl.isNullOrBlank()) Thread {
                            runCatching {
                                val bitmap = java.net.URL(thumbnailUrl).openStream().use { BitmapFactory.decodeStream(it) }
                                if (bitmap != null && isAdded) requireActivity().runOnUiThread {
                                    if (isAdded) previewThumb.setImageBitmap(bitmap)
                                }
                            }
                        }.start()
                    }
                }
            }
        })
        root.addView(MaterialButton(requireContext()).apply {
            text = "تنزيل تلقائي بأفضل جودة"
            setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.surface_card))
            setTextColor(ContextCompat.getColor(requireContext(), R.color.brand_white))
            setOnClickListener {
                val value = url.text.toString().trim()
                if (value.isBlank()) Toast.makeText(context, "أدخل رابطًا أولًا", Toast.LENGTH_SHORT).show()
                else activity.startDownload(value, MainActivity.MODE_VIDEO)
            }
        })
        root.addView(TextView(requireContext()).apply {
            text = "المحرك: ${EngineVersionHelper.get(requireContext())}"
            textSize = 12f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_muted))
            setPadding(4, 16, 4, 4)
        })
        return root
    }

    override fun onPause() {
        previewController?.pause()
        super.onPause()
    }

    override fun onDestroyView() {
        previewPlayerView?.player = null
        previewPlayerView = null
        previewController?.release()
        previewController = null
        super.onDestroyView()
    }
}

class DownloadsFragment : Fragment() {
    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val ctx = requireContext()
        val root = page(ctx, "التحميلات والسجل")
        val refresh = MaterialButton(ctx).apply { text = "تحديث القائمة" }
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        root.addView(refresh)
        root.addView(list)
        fun render() {
            list.removeAllViews()
            val wm = WorkManager.getInstance(ctx)
            val active = runCatching { wm.getWorkInfosByTag(DownloadWorker.TAG_DOWNLOAD).get() }.getOrDefault(emptyList())
            active.filter { !it.state.isFinished }.forEach { work ->
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(ctx).apply {
                    text = "تحميل نشط • ${work.state} • ${work.progress.getInt("progress", 0)}%"
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(MaterialButton(ctx).apply {
                    text = "إلغاء"; setOnClickListener { (activity as MainActivity).cancelDownload(work.id.toString()); render() }
                })
                list.addView(row)
            }
            list.addView(TextView(ctx).apply { text = "السجل المكتمل"; textSize = 18f })
            HistoryStore.all(ctx).forEach { item ->
                val uri = item.optString("uri")
                val mime = item.optString("mime", "application/octet-stream")
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(ctx).apply {
                    text = "${item.optString("title")}\n${item.optLong("size") / 1048576} MB"
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(MaterialButton(ctx).apply {
                    text = "فتح"; setOnClickListener { (activity as MainActivity).openFile(uri, mime) }
                })
                list.addView(row)
            }
        }
        refresh.setOnClickListener { render() }
        render()
        return root
    }
}

class SettingsFragment : Fragment() {
    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val activity = requireActivity() as MainActivity
        val context = requireContext()
        val root = page(context, "الإعدادات").apply { setPadding(20, 12, 20, 16); setBackgroundColor(android.graphics.Color.TRANSPARENT) }
        val prefs = context.getSharedPreferences("preview_quality", Context.MODE_PRIVATE)
        val heights = intArrayOf(0, 360, 480, 720, 1080)
        val labels = arrayOf("تلقائي", "360p", "480p", "720p", "1080p")
        fun button(label: String, action: () -> Unit) = MaterialButton(context).apply {
            text = label; isAllCaps = false; textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.brand_white))
            setBackgroundColor(ContextCompat.getColor(context, R.color.surface_card))
            setOnClickListener { action() }
        }
        fun row(a: String, actionA: () -> Unit, b: String, actionB: () -> Unit) {
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(button(a, actionA), LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginEnd = dp(6) })
            line.addView(button(b, actionB), LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginStart = dp(6) })
            root.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        row("جودة المعاينة", {
            val selected = heights.indexOf(prefs.getInt("max_height", 0)).coerceAtLeast(0)
            android.app.AlertDialog.Builder(context).setTitle("الجودة الافتراضية للمعاينة")
                .setSingleChoiceItems(labels, selected) { dialog, which ->
                    prefs.edit().putInt("max_height", heights[which]).apply()
                    dialog.dismiss()
                    Toast.makeText(context, "تم حفظ الجودة: ${labels[which]}", Toast.LENGTH_SHORT).show()
                }.setNegativeButton("إغلاق", null).show()
        }, "Cookies / Headers", { activity.showAccessSettings() })
        row("سجل التشخيص", { activity.showDiagnostics() }, "البحث عن تحديث", { activity.checkForAppUpdate(showUpToDate = true) })
        root.addView(TextView(context).apply {
            text = "تُحدّث محركات الاستخراج تلقائيًا في الخلفية عند الحاجة."
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.text_muted))
            setPadding(dp(4), dp(6), dp(4), 0)
        })
        return root
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}