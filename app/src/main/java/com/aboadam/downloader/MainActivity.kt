package com.aboadam.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File

class MainActivity : AppCompatActivity() {
    private var pendingUrl: String? = null
    private var pendingMode: String = MODE_VIDEO

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) Toast.makeText(this, "بدون إذن الإشعارات، شريط تقدم التحميل في الخلفية مش هيظهر.", Toast.LENGTH_LONG).show()
            pendingUrl?.let { enqueueDownload(it, pendingMode); pendingUrl = null }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        val etUrl = findViewById<TextInputEditText>(R.id.etUrl)
        val rgMode = findViewById<RadioGroup>(R.id.rgMode)
        findViewById<MaterialButton>(R.id.btnUpdateEngine).setOnClickListener { updateYtDlpEngine() }
        findViewById<MaterialButton>(R.id.btnDiagnostics).setOnClickListener { showDiagnostics() }
        findViewById<MaterialButton>(R.id.btnAccessSettings).setOnClickListener { showAccessSettings() }
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { etUrl.setText(it.trim()) }
        }
        findViewById<MaterialButton>(R.id.btnDownload).setOnClickListener {
            val url = etUrl.text?.toString()?.trim().orEmpty()
            if (url.isEmpty()) {
                Toast.makeText(this, getString(R.string.err_empty_url), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val mode = if (rgMode.checkedRadioButtonId == R.id.rbMp3) MODE_MP3 else MODE_VIDEO
            startDownloadWithNotificationCheck(url, mode)
        }
    }

    private fun startDownloadWithNotificationCheck(url: String, mode: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingUrl = url
            pendingMode = mode
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else enqueueDownload(url, mode)
    }

    private fun showAccessSettings() {
        val prefs = getSharedPreferences("downloader_private_settings", MODE_PRIVATE)
        val cookiesFile = File(noBackupFilesDir, "cookies.txt")
        val cookies = EditText(this).apply {
            minLines = 5
            maxLines = 9
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            hint = "Netscape cookies.txt content (اختياري)"
            setText(cookiesFile.takeIf { it.exists() }?.readText().orEmpty())
        }
        val headers = EditText(this).apply {
            minLines = 3
            maxLines = 6
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            hint = "Referer: https://www.facebook.com/\\nUser-Agent: ..."
            setText(prefs.getString("http_headers", "").orEmpty())
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 8, 40, 8)
            addView(TextView(this@MainActivity).apply { text = "Cookies بصيغة Netscape" })
            addView(cookies)
            addView(TextView(this@MainActivity).apply { text = "Headers — كل Header في سطر (Name: Value)" })
            addView(headers)
        }
        AlertDialog.Builder(this)
            .setTitle("إعدادات الوصول للمواقع")
            .setMessage("استخدم Cookies تملكها أو تملك حق استخدامها. تُحفظ محليًا داخل مساحة التطبيق الخاصة ولا تُضاف إلى سجل التشخيص.")
            .setView(layout)
            .setPositiveButton("حفظ") { _, _ ->
                runCatching {
                    if (cookies.text.isNullOrBlank()) cookiesFile.delete()
                    else cookiesFile.writeText(cookies.text.toString())
                    prefs.edit().putString("http_headers", headers.text.toString()).apply()
                    Toast.makeText(this, "تم حفظ الإعدادات محليًا", Toast.LENGTH_SHORT).show()
                }.onFailure { Toast.makeText(this, "تعذر حفظ الإعدادات: ${it.message}", Toast.LENGTH_LONG).show() }
            }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun showDiagnostics() {
        val logView = TextView(this).apply {
            text = DownloadDiagnostics.read(this@MainActivity)
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(24, 16, 24, 16)
        }
        val scroll = ScrollView(this).apply { addView(logView) }
        AlertDialog.Builder(this)
            .setTitle("سجل تشخيص التنزيل")
            .setView(scroll)
            .setPositiveButton("نسخ السجل") { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("AboAdam Downloader diagnostics", logView.text))
                Toast.makeText(this, "تم نسخ السجل", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("مسح السجل") { _, _ ->
                DownloadDiagnostics.clear(this)
                Toast.makeText(this, "تم مسح السجل", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null).show()
    }

    private fun updateYtDlpEngine() {
        Thread {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                com.yausername.ffmpeg.FFmpeg.getInstance().init(applicationContext)
                val before = YoutubeDL.versionName(applicationContext).orEmpty()
                DownloadDiagnostics.write(applicationContext, "ENGINE_UPDATE begin currentVersion=$before")
                val status = YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
                val after = YoutubeDL.versionName(applicationContext).orEmpty()
                DownloadDiagnostics.write(applicationContext, "ENGINE_UPDATE result=$status before=$before after=$after ffmpeg=initialized")
                runOnUiThread {
                    Toast.makeText(this, "yt-dlp: $status\\nقبل: $before\\nبعد: $after\\nFFmpeg: initialized", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                DownloadDiagnostics.write(applicationContext, "ENGINE_UPDATE FAILED ${e.stackTraceToString()}")
                runOnUiThread { Toast.makeText(this, "فشل تحديث المحرك: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun enqueueDownload(url: String, mode: String) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(Data.Builder().putString(DownloadWorker.KEY_URL, url).putString(DownloadWorker.KEY_MODE, mode).build())
            .build()
        WorkManager.getInstance(this).enqueue(request)
        WorkManager.getInstance(this).getWorkInfoByIdLiveData(request.id).observe(this) { info ->
            info ?: return@observe
            when (info.state) {
                WorkInfo.State.SUCCEEDED -> Toast.makeText(this, "تم التحميل وحفظ الملف في Downloads/AboAdamDownloader", Toast.LENGTH_LONG).show()
                WorkInfo.State.FAILED -> Toast.makeText(this, "فشل التحميل. افتح سجل التشخيص لمعرفة الخطأ الحقيقي.", Toast.LENGTH_LONG).show()
                else -> Unit
            }
        }
        Toast.makeText(this, getString(R.string.queued_msg), Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val MODE_VIDEO = "video"
        const val MODE_MP3 = "mp3"
    }
}
