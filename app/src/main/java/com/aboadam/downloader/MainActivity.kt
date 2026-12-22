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
import androidx.work.WorkManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText

class MainActivity : AppCompatActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        val etUrl = findViewById<TextInputEditText>(R.id.etUrl)
        val rgMode = findViewById<RadioGroup>(R.id.rgMode)
        val btnDownload = findViewById<MaterialButton>(R.id.btnDownload)

        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { etUrl.setText(it.trim()) }
        }

        btnDownload.setOnClickListener {
            val url = etUrl.text?.toString()?.trim().orEmpty()
            if (url.isEmpty()) {
                Toast.makeText(this, getString(R.string.err_empty_url), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val mode = if (rgMode.checkedRadioButtonId == R.id.rbMp3) DownloadWorker.MODE_MP3 else DownloadWorker.MODE_VIDEO
            val input = Data.Builder()
                .putString(DownloadWorker.KEY_URL, url)
                .putString(DownloadWorker.KEY_MODE, mode)
                .build()
            val request = OneTimeWorkRequestBuilder<DownloadWorker>().setInputData(input).build()
            WorkManager.getInstance(this).enqueue(request)
            Toast.makeText(this, getString(R.string.queued_msg), Toast.LENGTH_SHORT).show()
        }
    }
}
