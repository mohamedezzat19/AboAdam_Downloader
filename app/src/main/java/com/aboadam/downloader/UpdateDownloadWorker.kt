package com.aboadam.downloader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class UpdateDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val downloadUrl = inputData.getString(KEY_URL) ?: return Result.failure()
        val versionName = inputData.getString(KEY_VERSION).orEmpty()
        val apk = File(applicationContext.cacheDir, "updates/aboadam-update.apk")
        return try {
            apk.parentFile?.mkdirs()
            setForeground(foregroundInfo(0, "جارٍ الاتصال بخادم التحديث..."))
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "AboAdam-Downloader-Android")
                    setRequestProperty("Accept", "application/vnd.android.package-archive")
                }
                val code = connection.responseCode
                if (code !in 200..299) error("HTTP $code أثناء تنزيل التحديث")
                val total = connection.contentLengthLong
                var downloaded = 0L
                var lastUpdate = 0L
                connection.inputStream.use { input ->
                    FileOutputStream(apk).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            if (isStopped) throw InterruptedException("تم إلغاء تنزيل التحديث")
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            downloaded += count
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate >= 350L) {
                                val percent = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                                setForeground(foregroundInfo(percent,
                                    progressText(percent, downloaded, total)))
                                lastUpdate = now
                            }
                        }
                        output.fd.sync()
                    }
                }
            } finally {
                connection?.disconnect()
            }

            if (!apk.isFile || apk.length() < 1_000_000L) error("ملف التحديث ناقص أو غير صالح")
            val archive = applicationContext.packageManager.getPackageArchiveInfo(
                apk.absolutePath, PackageManager.GET_META_DATA
            ) ?: error("تعذر قراءة بيانات APK")
            if (archive.packageName != applicationContext.packageName) {
                error("ملف التحديث لا يخص AboAdam Downloader")
            }
            val downloadedCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
            val installed = applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0)
            val installedCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
            if (downloadedCode <= installedCode) error("نسخة APK ليست أحدث من النسخة المثبتة")

            val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit().putLong(KEY_PENDING_VERSION_CODE, downloadedCode)
                .putString(KEY_PENDING_VERSION_NAME, versionName).apply()

            NotificationManagerCompat.from(applicationContext).cancel(NOTIFICATION_PROGRESS)
            NotificationManagerCompat.from(applicationContext).notify(
                NOTIFICATION_READY, readyNotification(apk, downloadedCode, versionName)
            )
            Result.success()
        } catch (e: InterruptedException) {
            apk.delete()
            NotificationManagerCompat.from(applicationContext).cancel(NOTIFICATION_PROGRESS)
            Result.failure()
        } catch (e: Exception) {
            apk.delete()
            NotificationManagerCompat.from(applicationContext).cancel(NOTIFICATION_PROGRESS)
            NotificationManagerCompat.from(applicationContext).notify(
                NOTIFICATION_FAILED,
                NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("تعذر تنزيل تحديث AboAdam Downloader")
                    .setContentText(e.message?.take(140) ?: "حدث خطأ أثناء تنزيل ملف التحديث")
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .build()
            )
            DownloadDiagnostics.write(applicationContext, "APP_UPDATE_DOWNLOAD_FAILED ${e.javaClass.simpleName}: ${e.message}\n${e.stackTraceToString()}")
            Result.failure()
        }
    }

    private fun progressText(percent: Int, downloaded: Long, total: Long): String {
        val current = formatBytes(downloaded)
        return if (total > 0L) "تنزيل التحديث • $percent% • $current / ${formatBytes(total)}"
        else "تنزيل التحديث • $current"
    }

    private fun foregroundInfo(percent: Int, text: String): ForegroundInfo {
        ensureChannel()
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("AboAdam Downloader")
            .setContentText(text)
            .setProgress(100, percent, percent == 0)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_PROGRESS, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(NOTIFICATION_PROGRESS, notification)
    }

    private fun readyNotification(apk: File, versionCode: Long, versionName: String): android.app.Notification {
        ensureChannel()
        val launch = Intent(applicationContext, MainActivity::class.java).apply {
            putExtra(EXTRA_INSTALL_PATH, apk.absolutePath)
            putExtra(EXTRA_TARGET_VERSION_CODE, versionCode)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pending = android.app.PendingIntent.getActivity(
            applicationContext, 2202, launch,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 23) android.app.PendingIntent.FLAG_IMMUTABLE else 0)
        )
        return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("تحديث AboAdam Downloader جاهز")
            .setContentText("اضغط هنا لفتح مُثبّت التطبيق • ${versionName.ifBlank { "نسخة جديدة" }}")
            .setStyle(NotificationCompat.BigTextStyle().bigText("اكتمل تنزيل التحديث والتحقق من ملف APK. اضغط على الإشعار لفتح مُثبّت أندرويد."))
            .setContentIntent(pending)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, "تحديث التطبيق", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "تقدم تنزيل تحديث AboAdam Downloader وإشعار التثبيت" })
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    companion object {
        const val KEY_URL = "update_url"
        const val KEY_VERSION = "update_version"
        const val TAG_UPDATE = "aboadam_app_update"
        const val EXTRA_INSTALL_PATH = "aboadam_install_update_path"
        const val EXTRA_TARGET_VERSION_CODE = "aboadam_target_version_code"
        const val PREFS = "aboadam_update_state"
        const val KEY_PENDING_VERSION_CODE = "pending_version_code"
        const val KEY_PENDING_VERSION_NAME = "pending_version_name"
        const val CHANNEL_ID = "aboadam_app_updates"
        const val NOTIFICATION_PROGRESS = 2201
        const val NOTIFICATION_READY = 2202
        const val NOTIFICATION_FAILED = 2203
    }
}
