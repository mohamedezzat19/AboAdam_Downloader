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
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

class DownloadWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return Result.failure()
        val mode = inputData.getString(KEY_MODE) ?: "video"
        setForeground(createForegroundInfo(0, "جاري فحص الرابط..."))
        DownloadDiagnostics.write(applicationContext, "===== JOB START mode=$mode url=${url.substringBefore("?")} [query redacted] =====")
        return try {
            val output = runDownloaderEngine(url, mode) { progress ->
                setForegroundAsync(createForegroundInfo(progress, "جاري التحميل ($progress%)"))
            }
            saveToDownloads(output, if (mode == "mp3") "audio/mpeg" else "video/mp4")
            DownloadDiagnostics.write(applicationContext, "SAVE SUCCESS file=${output.name} bytes=${output.length()}")
            output.delete()
            Result.success()
        } catch (e: Exception) {
            DownloadDiagnostics.write(applicationContext, "JOB FAILED type=${e.javaClass.name} message=${e.message}\nstack=${e.stackTraceToString()}")
            Result.failure()
        }
    }

    private fun runDownloaderEngine(url: String, mode: String, onProgress: (Int) -> Unit): File {
        val context = applicationContext
        val outDir = File(context.cacheDir, "dl_${System.currentTimeMillis()}").apply { mkdirs() }
        val youtubeDL = YoutubeDL.getInstance()
        DownloadDiagnostics.write(context, "ENGINE_INIT begin")
        youtubeDL.init(context)
        com.yausername.ffmpeg.FFmpeg.getInstance().init(context)
        DownloadDiagnostics.write(context, "ENGINE_INIT success ytDlpVersion=${YoutubeDL.versionName(context)} ffmpeg=initialized")

        val prefs = context.getSharedPreferences("downloader_private_settings", Context.MODE_PRIVATE)
        val cookies = File(context.noBackupFilesDir, "cookies.txt")
        val headers = prefs.getString("http_headers", "").orEmpty()
        fun applyAccessOptions(request: YoutubeDLRequest) {
            if (cookies.exists() && cookies.length() > 0) request.addOption("--cookies", cookies.absolutePath)
            headers.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && it.contains(':') }.forEach {
                request.addOption("--add-headers", it)
            }
        }

        DownloadDiagnostics.write(context, "GET_INFO begin")
        val infoRequest = YoutubeDLRequest(url).apply { applyAccessOptions(this) }
        val info = try {
            youtubeDL.getInfo(infoRequest)
        } catch (e: Exception) {
            DownloadDiagnostics.write(context, "GET_INFO FAILED type=${e.javaClass.name} message=${e.message}\nstack=${e.stackTraceToString()}")
            throw e
        }
        DownloadDiagnostics.write(context, "GET_INFO SUCCESS title=${info.title} id=${info.id} duration=${info.duration}")

        val ext = if (mode == "mp3") "mp3" else "mp4"
        val request = YoutubeDLRequest(url).apply {
            addOption("-o", File(outDir, "%(title).80s.%(ext)s").absolutePath)
            applyAccessOptions(this)
            if (mode == "mp3") {
                addOption("-x")
                addOption("--audio-format", "mp3")
                addOption("--audio-quality", "0")
            } else {
                addOption("-f", "bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best")
                addOption("--merge-output-format", "mp4")
            }
        }
        DownloadDiagnostics.write(context, "EXECUTE begin mode=$mode")
        val response = try {
            youtubeDL.execute(request) { progress, eta, line ->
                if (line.isNotBlank()) DownloadDiagnostics.write(context, "YT_DLP_STDOUT $line")
                onProgress(progress.toInt().coerceIn(0, 100))
            }
        } catch (e: Exception) {
            DownloadDiagnostics.write(context, "EXECUTE FAILED type=${e.javaClass.name} message=${e.message}\nstack=${e.stackTraceToString()}")
            throw e
        }
        DownloadDiagnostics.write(context, "EXECUTE EXIT exitCode=${response.exitCode} elapsedMs=${response.elapsedTime}")
        DownloadDiagnostics.write(context, "YT_DLP_STDOUT_FULL\\n${response.out}")
        DownloadDiagnostics.write(context, "YT_DLP_STDERR_FULL\\n${response.err}")
        return outDir.listFiles()?.maxByOrNull { it.lastModified() } ?: error("No output file generated; yt-dlp exited ${response.exitCode}")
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
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore insert returned null")
        resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
            ?: error("Could not open output stream for Downloads")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
    }

    private fun createForegroundInfo(progress: Int, text: String): ForegroundInfo {
        val channelId = "aboadam_downloads"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) manager.createNotificationChannel(
            NotificationChannel(channelId, "Downloads", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("أبو آدم Downloader")
            .setContentText(text)
            .setProgress(100, progress, progress == 0)
            .setOngoing(true).build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(1001, notification)
    }

    companion object {
        const val KEY_URL = "url"
        const val KEY_MODE = "mode"
    }
}
