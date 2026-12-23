package com.aboadam.downloader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val latestVersion: String,
    val changelog: String,
    val apkDownloadUrl: String
)

class AutoUpdater(
    private val context: Context,
    private val githubOwner: String = "mohamedezzat19",
    private val githubRepo: String = "AboAdam_Downloader"
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun checkForUpdates(currentVersion: String): UpdateInfo? =
        withContext(Dispatchers.IO) {
            runCatching {
                val baseUrl = context.getSharedPreferences(
                    "downloader_private_settings", Context.MODE_PRIVATE
                ).getString("updates_worker_url", "").orEmpty().trim().trimEnd('/')
                if (baseUrl.isBlank() || !baseUrl.startsWith("https://")) return@withContext null
                val request = Request.Builder().url("$baseUrl/updates/latest")
                    .header("Accept", "application/json")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val json = JSONObject(response.body?.string() ?: return@withContext null)
                    val version = json.optString("version").ifBlank {
                        json.optString("latestVersion")
                    }.removePrefix("v").trim()
                    val downloadUrl = json.optString("downloadUrl").takeIf { it.startsWith("https://") }
                    if (downloadUrl != null && version.isNotBlank() && isNewerVersion(version, currentVersion)) {
                        UpdateInfo(version, json.optString("changelog", "تحسينات وإصلاحات"), downloadUrl)
                    } else null
                }
            }.getOrNull()
        }

    suspend fun downloadAndInstallApk(apkUrl: String, onProgress: (Int) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(apkUrl).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext false
                    val body = response.body ?: return@withContext false
                    val total = body.contentLength()
                    val directory = File(context.cacheDir, "updates").apply { mkdirs() }
                    val apk = File(directory, "update.apk")
                    body.byteStream().use { input ->
                        FileOutputStream(apk).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var downloaded = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                downloaded += count
                                if (total > 0L) {
                                    val progress = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                                    withContext(Dispatchers.Main) { onProgress(progress) }
                                }
                            }
                            output.fd.sync()
                        }
                    }
                    if (!apk.isFile || apk.length() == 0L) return@withContext false
                    withContext(Dispatchers.Main) { installApk(apk) }
                    true
                }
            }.getOrDefault(false)
        }

    private fun installApk(apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            context.startActivity(Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    private fun isNewerVersion(remote: String, local: String): Boolean {
        val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val l = local.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }
}
