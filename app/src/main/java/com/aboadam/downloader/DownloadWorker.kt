package com.aboadam.downloader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import java.io.File

class DownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return Result.failure()
        val mode = inputData.getString(KEY_MODE) ?: "video"

        setForeground(createForegroundInfo(0, "جاري التحضير..."))

        return try {
            val tempFile = runDownloaderEngine(url, mode) { progress ->
                setForegroundAsync(createForegroundInfo(progress, "جاري التحميل ($progress%)"))
            }
            val mime = if (mode == "mp3") "audio/mpeg" else "video/mp4"
            saveToDownloads(tempFile, mime)
            tempFile.delete()
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun runDownloaderEngine(
        url: String,
        mode: String,
        onProgress: (Int) -> Unit
    ): File {
        val ext = if (mode == "mp3") "mp3" else "mp4"
        val outDir = File(applicationContext.cacheDir, "dl_${System.currentTimeMillis()}").apply { mkdirs() }
        // Initialize native engines on demand, not during application startup.
        com.yausername.youtubedl_android.YoutubeDL.getInstance().init(applicationContext)
        com.yausername.ffmpeg.FFmpeg.getInstance().init(applicationContext)

        val request = com.yausername.youtubedl_android.YoutubeDLRequest(url).apply {
            addOption("-o", File(outDir, "%(title).80s.%(ext)s").absolutePath)
            if (mode == "mp3") {
                addOption("-x")
                addOption("--audio-format", "mp3")
                addOption("--audio-quality", "0")
            } else {
                addOption("-f", "bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best")
                addOption("--merge-output-format", "mp4")
            }
        }
        com.yausername.youtubedl_android.YoutubeDL.getInstance().execute(request) { progress, _, _ ->
            onProgress(progress.toInt().coerceIn(0, 100))
        }
        return outDir.listFiles()?.maxByOrNull { it.lastModified() }
            ?: error("No output file generated")
    }

    private fun saveToDownloads(source: File, mimeType: String) {
        val resolver = applicationContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, source.name)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AboAdamDownloader")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.openOutputStream(uri)?.use { out ->
            source.inputStream().use { it.copyTo(out) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
    }

    private fun createForegroundInfo(progress: Int, text: String): ForegroundInfo {
        val channelId = "aboadam_downloads"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Downloads", NotificationManager.IMPORTANCE_LOW)
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("أبو آدم Downloader")
            .setContentText(text)
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .build()
        // Android 14+ requires an explicit foreground-service type in the
        // ForegroundInfo itself; the manifest declaration alone is not enough.
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                1001,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(1001, notification)
        }
    }

    companion object {
        const val KEY_URL = "url"
        const val KEY_MODE = "mode"
    }
}
