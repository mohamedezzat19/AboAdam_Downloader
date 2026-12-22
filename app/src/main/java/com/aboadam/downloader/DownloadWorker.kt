package com.aboadam.downloader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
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
        val outFile = File(applicationContext.cacheDir, "aboadam_${System.currentTimeMillis()}.$ext")
        onProgress(50)
        // TODO: Replace with yt-dlp + FFmpeg execution writing to outFile
        outFile.writeBytes(url.toByteArray())
        onProgress(100)
        return outFile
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
        return ForegroundInfo(1001, notification)
    }

    companion object {
        const val KEY_URL = "url"
        const val KEY_MODE = "mode"
    }
}
