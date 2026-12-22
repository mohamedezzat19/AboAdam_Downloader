package com.aboadam.downloader

import android.content.Intent
import android.os.Bundle
import android.widget.RadioGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val etUrl = findViewById<TextInputEditText>(R.id.etUrl)
        val rgMode = findViewById<RadioGroup>(R.id.rgMode)
        val btnDownload = findViewById<MaterialButton>(R.id.btnDownload)

        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { sharedText ->
                etUrl.setText(sharedText.trim())
            }
        }

        btnDownload.setOnClickListener {
            val url = etUrl.text?.toString()?.trim().orEmpty()
            if (url.isEmpty()) {
                Toast.makeText(this, getString(R.string.err_empty_url), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val mode = if (rgMode.checkedRadioButtonId == R.id.rbMp3) "mp3" else "video"
            val input = Data.Builder()
                .putString(DownloadWorker.KEY_URL, url)
                .putString(DownloadWorker.KEY_MODE, mode)
                .build()

            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(input)
                .build()

            WorkManager.getInstance(this).enqueue(request)
            Toast.makeText(this, getString(R.string.queued_msg), Toast.LENGTH_SHORT).show()
        }
    }
}
