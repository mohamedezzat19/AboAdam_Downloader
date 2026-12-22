package com.aboadam.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.RadioGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText

class MainActivity : AppCompatActivity() {
    private var pendingUrl: String? = null
    private var pendingMode: String = MODE_VIDEO

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(
                    this,
                    "بدون إذن الإشعارات، شريط تقدم التحميل في الخلفية مش هيظهر.",
                    Toast.LENGTH_LONG
                ).show()
            }
            pendingUrl?.let { url ->
                enqueueDownload(url, pendingMode)
                pendingUrl = null
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val etUrl = findViewById<TextInputEditText>(R.id.etUrl)
        val rgMode = findViewById<RadioGroup>(R.id.rgMode)
        val btnDownload = findViewById<MaterialButton>(R.id.btnDownload)
        val btnUpdateEngine = findViewById<MaterialButton>(R.id.btnUpdateEngine)

        btnUpdateEngine.setOnClickListener { updateYtDlpEngine() }

        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { etUrl.setText(it.trim()) }
        }

        btnDownload.setOnClickListener {
            val url = etUrl.text?.toString()?.trim().orEmpty()
            if (url.isEmpty()) {
                Toast.makeText(this, getString(R.string.err_empty_url), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val mode = if (rgMode.checkedRadioButtonId == R.id.rbMp3) {
                MODE_MP3
            } else {
                MODE_VIDEO
            }
            startDownloadWithNotificationCheck(url, mode)
        }
    }

    private fun startDownloadWithNotificationCheck(url: String, mode: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            val granted = ContextCompat.checkSelfPermission(this, permission) ==
                PackageManager.PERMISSION_GRANTED

            if (!granted) {
                pendingUrl = url
                pendingMode = mode
                requestNotificationPermission.launch(permission)
                return
            }
        }
        enqueueDownload(url, mode)
    }

    private fun updateYtDlpEngine() {
        Thread {
            try {
                val youtubeDL = com.yausername.youtubedl_android.YoutubeDL.getInstance()
                youtubeDL.init(applicationContext)
                val status = youtubeDL.updateYoutubeDL(applicationContext)
                runOnUiThread {
                    val msg = when (status) {
                        com.yausername.youtubedl_android.YoutubeDL.UpdateStatus.DONE -> "تم تحديث محرك yt-dlp بنجاح"
                        com.yausername.youtubedl_android.YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "المحرك محدّث بالفعل"
                        else -> "تعذر تحديث المحرك دلوقتي"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            } catch (_: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "حصل خطأ أثناء تحديث المحرك", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun enqueueDownload(url: String, mode: String) {
        val input = Data.Builder()
            .putString(DownloadWorker.KEY_URL, url)
            .putString(DownloadWorker.KEY_MODE, mode)
            .build()
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(input)
            .build()
        WorkManager.getInstance(this).enqueue(request)
        WorkManager.getInstance(this)
            .getWorkInfoByIdLiveData(request.id)
            .observe(this) { info ->
                info ?: return@observe
                when (info.state) {
                    WorkInfo.State.SUCCEEDED -> {
                        Toast.makeText(
                            this,
                            "تم التحميل وحفظ الملف في Downloads/AboAdamDownloader",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    WorkInfo.State.FAILED -> {
                        Toast.makeText(
                            this,
                            "فشل التحميل، جرّب رابط تاني أو راجع الاتصال",
                            Toast.LENGTH_LONG
                        ).show()
                    }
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
