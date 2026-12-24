package com.aboadam.downloader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

class DownloadWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return Result.failure()
        val mode = inputData.getString(KEY_MODE) ?: "video"
        val formatId = inputData.getString(KEY_FORMAT)
        val requestedTitle = inputData.getString(KEY_TITLE)
        val extraOptions: Array<String> = inputData.getStringArray(KEY_EXTRA_OPTIONS)?.map { it.toString() }?.toTypedArray() ?: emptyArray()
        setForeground(createForegroundInfo(0, "جاري فحص الرابط..."))
        DownloadDiagnostics.write(applicationContext, "===== JOB START mode=$mode url=${url.substringBefore("?")} [query redacted] =====")
        return try {
            val output = runDownloaderEngine(url, mode, formatId, requestedTitle, extraOptions) { p ->
                val progressData = Data.Builder().putInt("progress", p.percent)
                    .putString("speed", p.speed.orEmpty()).putString("eta", p.eta.orEmpty())
                    .putString("fragment", p.fragment.orEmpty()).build()
                setProgressAsync(progressData)
                setForegroundAsync(createForegroundInfo(p.percent, progressText(p)))
            }
            val mime = if (mode == "mp3") "audio/mpeg" else when (output.extension.lowercase()) {
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                else -> "video/mp4"
            }
            val savedUri = saveToDownloads(output, mime)
            HistoryStore.add(applicationContext, output.name, savedUri.toString(), mime, output.length())
            DownloadDiagnostics.write(applicationContext, "SAVE SUCCESS uri=$savedUri file=${output.name} bytes=${output.length()}")
            output.delete()
            showCompletedNotification(output.name, savedUri, mime)
            Result.success(Data.Builder()
                .putString(KEY_RESULT_URI, savedUri.toString())
                .putString(KEY_RESULT_NAME, output.name)
                .putString(KEY_RESULT_MIME, mime)
                .build())
        } catch (e: Exception) {
            DownloadDiagnostics.write(applicationContext, "JOB FAILED type=${e.javaClass.name} message=${e.message}\nstack=${e.stackTraceToString()}")
            Result.failure()
        }
    }

    private fun sanitizeFileName(value: String): String = value
        .filter { it.code >= 32 && it.code !in intArrayOf(47, 92, 58, 42, 63, 34, 60, 62, 124) }
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(90)
        .ifBlank { "AboAdam Video" }

    private fun progressText(p: DownloadProgress): String = buildString {
        append("جاري التحميل (${p.percent}%)")
        p.fragment?.let { append(" • مقطع $it") }
        p.speed?.let { append(" • $it") }
        p.eta?.let { append(" • ETA $it") }
    }

    private fun runDownloaderEngine(url: String, mode: String, formatId: String?, requestedTitle: String?, extraOptions: Array<String>, onProgress: (DownloadProgress) -> Unit): File {
        val context = applicationContext
        val outDir = File(context.cacheDir, "dl_${System.currentTimeMillis()}").apply { mkdirs() }
        val youtubeDL = YoutubeDL.getInstance()
        DownloadDiagnostics.write(context, "ENGINE_INIT begin")
        youtubeDL.init(context)
        com.yausername.ffmpeg.FFmpeg.getInstance().init(context)
        DownloadDiagnostics.write(context, "ENGINE_INIT success ytDlpVersion=${EngineVersionHelper.get(context)} ffmpeg=initialized")

        val prefs = context.getSharedPreferences("downloader_private_settings", Context.MODE_PRIVATE)
        val cookies = CookiesManager.read(context)
        val headers = prefs.getString("http_headers", "").orEmpty()
        val profile = PlatformConfig.resolveProfile(url)
        fun applyAccessOptions(request: YoutubeDLRequest, download: Boolean = false) {
            PlatformConfig.applyTo(request, url, context, includeDownloadDefaults = download)
            headers.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && it.contains(':') }.forEach {
                request.addOption("--add-headers", it)
            }
        }

        DownloadDiagnostics.write(context, "PLATFORM profile=${profile.name} cookies=${cookies != null} cookieHint=${profile.requiresCookiesHint}")
        DownloadDiagnostics.write(context, "GET_INFO begin")
        val infoRequest = YoutubeDLRequest(url).apply {
            applyAccessOptions(this)
            var i = 0
            while (i < extraOptions.size) {
                val option = extraOptions[i]
                val next = extraOptions.getOrNull(i + 1)
                if (next != null && !next.startsWith("--")) { addOption(option, next); i += 2 }
                else { addOption(option); i += 1 }
            }
        }
        val info = youtubeDL.getInfo(infoRequest)
        val outputTitle = sanitizeFileName(requestedTitle?.takeIf { it.isNotBlank() } ?: info.title.orEmpty())
        DownloadDiagnostics.write(context, "GET_INFO SUCCESS title=${info.title} id=${info.id} formats=${info.formats?.size ?: 0} outputTitle=$outputTitle")

        val request = YoutubeDLRequest(url).apply {
            addOption("-o", File(outDir, "$outputTitle.%(ext)s").absolutePath)
            applyAccessOptions(this, download = true)
            if (mode == "mp3") {
                addOption("-x"); addOption("--audio-format", "mp3"); addOption("--audio-quality", "0")
                if (!formatId.isNullOrBlank()) addOption("-f", formatId)
            } else {
                addOption("-f", formatId?.takeIf { it.isNotBlank() } ?: "bestvideo+bestaudio/best")
                addOption("--merge-output-format", "mp4")
            }
            var optionIndex = 0
            while (optionIndex < extraOptions.size) {
                val option = extraOptions[optionIndex]
                val next = extraOptions.getOrNull(optionIndex + 1)
                if (next != null && !next.startsWith("--")) {
                    addOption(option, next)
                    optionIndex += 2
                } else {
                    addOption(option)
                    optionIndex += 1
                }
            }
        }
        val response = youtubeDL.execute(request, null, true) { progress, _, line ->
            if (line.isNotBlank()) DownloadDiagnostics.write(context, "YT_DLP_PROGRESS $line")
            onProgress(ProgressParser.parse(line, progress))
        }
        DownloadDiagnostics.write(context, "EXECUTE EXIT exitCode=${response.exitCode} elapsedMs=${response.elapsedTime}")
        if (response.exitCode != 0) error("yt-dlp exited with code ${response.exitCode}: ${response.err.take(1000)}")
        val file = outDir.listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() }
            ?: error("No output file generated despite exitCode=0")
        if (file.length() <= 0L) error("Downloaded file is empty")
        return file
    }

    private fun saveToDownloads(source: File, mimeType: String): Uri {
        val resolver = applicationContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, source.name)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AboAdamDownloader")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore insert returned null")
        try {
            resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
                ?: error("Could not open output stream for Downloads")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                if (resolver.update(uri, publish, null, null) <= 0) error("Could not publish MediaStore item")
            }
            return uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    private fun showCompletedNotification(fileName: String, uri: Uri, mime: String) {
        val context = applicationContext
        val channelId = "aboadam_download_complete_v2"
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "اكتمال التحميل", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "إشعار منبثق عند اكتمال تنزيل الفيديو أو الصوت"
                    enableVibration(true)
                }
            )
        }

        val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 23) android.app.PendingIntent.FLAG_IMMUTABLE else 0)
        val openIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = android.content.ClipData.newUri(context.contentResolver, fileName, uri)
        }
        val openPending = android.app.PendingIntent.getActivity(
            context, (id.hashCode() xor 0x4101), openIntent, flags
        )

        val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = mime
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = android.content.ClipData.newUri(context.contentResolver, fileName, uri)
        }
        val chooser = android.content.Intent.createChooser(shareIntent, "مشاركة $fileName").apply {
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val sharePending = android.app.PendingIntent.getActivity(
            context, (id.hashCode() xor 0x4102), chooser, flags
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("اكتمل التحميل")
            .setContentText(fileName)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$fileName جاهز الآن. يمكنك فتحه أو مشاركته."))
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_view, "فتح", openPending)
            .addAction(android.R.drawable.ic_menu_share, "مشاركة", sharePending)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        androidx.core.app.NotificationManagerCompat.from(context)
            .notify(20_000 + (id.hashCode() and 0x3FFF), notification)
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
        const val KEY_FORMAT = "format"
        const val KEY_TITLE = "download_title"
        const val KEY_EXTRA_OPTIONS = "extra_options"
        const val KEY_RESULT_URI = "result_uri"
        const val KEY_RESULT_NAME = "result_name"
        const val KEY_RESULT_MIME = "result_mime"
        const val TAG_DOWNLOAD = "aboadam_download"
    }
}
