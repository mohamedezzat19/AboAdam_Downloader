package com.aboadam.downloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import dev.ffmpegkit_maintained.ytdlp.DownloadProgressCallback
import dev.ffmpegkit_maintained.ytdlp.YtDlp
import dev.ffmpegkit_maintained.ytdlp.YtDlpRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID

class DownloadWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val url = inputData.getString(KEY_URL)?.trim().orEmpty()
        val mode = inputData.getString(KEY_MODE) ?: MODE_VIDEO
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return@withContext Result.failure(workDataOf(KEY_ERROR to "Invalid URL"))
        }

        createNotificationChannel()
        setForeground(createForegroundInfo(0, "جاري تجهيز محرك التحميل"))
        val workDir = File(applicationContext.cacheDir, "downloads/" + UUID.randomUUID())
        if (!workDir.mkdirs() && !workDir.isDirectory) {
            return@withContext Result.failure(workDataOf(KEY_ERROR to "Cannot create temp folder"))
        }

        try {
            YtDlp.init(applicationContext)
            val template = File(workDir, "source.%(ext)s").absolutePath
            val request = YtDlpRequest(url).setOutputTemplate(template).addOption("--no-playlist")
            if (mode == MODE_MP3) request.addOption("-f", "bestaudio/best")
            else request.addOption("-f", "best[ext=mp4]/best")

            val response = YtDlp.execute(request, DownloadProgressCallback { progress, eta, line ->
                val percent = progress.toInt().coerceIn(0, 100)
                setProgressAsync(workDataOf(KEY_PROGRESS to percent, KEY_STATUS to line))
                notificationManager().notify(NOTIFICATION_ID, buildNotification(percent, "جاري التنزيل • المتبقي " + eta.coerceAtLeast(0) + " ثانية"))
            })
            if (!response.isSuccess) {
                return@withContext Result.failure(workDataOf(KEY_ERROR to "yt-dlp exit code: " + response.exitCode))
            }

            val downloaded = workDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.maxByOrNull { it.length() }
                ?: return@withContext Result.failure(workDataOf(KEY_ERROR to "Downloaded file not found"))

            val output = File(workDir, if (mode == MODE_MP3) "AboAdam-audio.mp3" else "AboAdam-video.mp4")
            val command = if (mode == MODE_MP3) {
                "-y -i " + quote(downloaded.absolutePath) + " -vn -codec:a libmp3lame -q:a 2 " + quote(output.absolutePath)
            } else {
                "-y -i " + quote(downloaded.absolutePath) + " -map 0:v:0? -map 0:a:0? -c:v libx264 -preset ultrafast -crf 23 -c:a aac -b:a 160k -movflags +faststart " + quote(output.absolutePath)
            }
            val ffmpegSession = FFmpegKit.execute(command)
            if (!ReturnCode.isSuccess(ffmpegSession.returnCode) || !output.exists() || output.length() == 0L) {
                return@withContext Result.failure(workDataOf(KEY_ERROR to "FFmpeg failed: " + (ffmpegSession.failStackTrace ?: ffmpegSession.returnCode)))
            }

            val savedUri = saveToDownloads(output, mode)
                ?: return@withContext Result.failure(workDataOf(KEY_ERROR to "Could not save output to Downloads"))
            setProgress(workDataOf(KEY_PROGRESS to 100, KEY_STATUS to "اكتمل التحميل"))
            notificationManager().notify(NOTIFICATION_ID, buildNotification(100, "اكتمل الحفظ في Downloads"))
            Result.success(workDataOf(KEY_SAVED_URI to savedUri.toString(), KEY_MODE to mode))
        } catch (error: Exception) {
            Result.failure(workDataOf(KEY_ERROR to (error.message ?: error.javaClass.simpleName)))
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun saveToDownloads(source: File, mode: String): Uri? {
        val isAudio = mode == MODE_MP3
        val mime = if (isAudio) "audio/mpeg" else "video/mp4"
        val extension = if (isAudio) "mp3" else "mp4"
        val name = "AboAdam-" + System.currentTimeMillis() + "." + extension
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AboAdamDownloader")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = applicationContext.contentResolver.insert(collection, values) ?: return null
            try {
                applicationContext.contentResolver.openOutputStream(uri)?.use { output ->
                    FileInputStream(source).use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("Cannot open destination")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                applicationContext.contentResolver.update(uri, values, null, null)
                return uri
            } catch (error: Exception) {
                applicationContext.contentResolver.delete(uri, null, null)
                throw error
            }
        }
        @Suppress("DEPRECATION")
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val targetDir = File(publicDownloads, "AboAdamDownloader")
        if (!targetDir.exists()) targetDir.mkdirs()
        val target = File(targetDir, name)
        FileInputStream(source).use { input -> FileOutputStream(target).use { output -> input.copyTo(output) } }
        return Uri.fromFile(target)
    }

    private fun createForegroundInfo(progress: Int, message: String): ForegroundInfo {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else 0
        return ForegroundInfo(NOTIFICATION_ID, buildNotification(progress, message), type)
    }

    private fun buildNotification(progress: Int, message: String): Notification {
        val openApp = PendingIntent.getActivity(
            applicationContext, 0, Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("AboAdam Downloader")
            .setContentText(message)
            .setContentIntent(openApp)
            .setOnlyAlertOnce(true)
            .setOngoing(progress < 100)
            .setProgress(100, progress, false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager().createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "تنزيلات AboAdam", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notificationManager() =
        applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun quote(path: String) = "\"" + path.replace("\"", "\\\"") + "\""

    companion object {
        const val KEY_URL = "url"
        const val KEY_MODE = "mode"
        const val KEY_PROGRESS = "progress"
        const val KEY_STATUS = "status"
        const val KEY_ERROR = "error"
        const val KEY_SAVED_URI = "saved_uri"
        const val MODE_VIDEO = "video"
        const val MODE_MP3 = "mp3"
        private const val CHANNEL_ID = "aboadam_downloads"
        private const val NOTIFICATION_ID = 4201
    }
}
