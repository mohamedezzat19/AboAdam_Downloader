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
    val currentVersion: String,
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
                // Public GitHub Releases API: no Worker URL or embedded token required.
                val apiUrl = "https://api.github.com/repos/$githubOwner/$githubRepo/releases/latest"
                val request = Request.Builder()
                    .url(apiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "AboAdam-Downloader-Android")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val json = JSONObject(response.body?.string() ?: return@withContext null)
                    if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
                        return@withContext null
                    }

                    val version = json.optString("tag_name")
                        .removePrefix("v")
                        .removePrefix("V")
                        .trim()
                    val assets = json.optJSONArray("assets") ?: return@withContext null
                    var downloadUrl: String? = null
                    for (index in 0 until assets.length()) {
                        val asset = assets.optJSONObject(index) ?: continue
                        val name = asset.optString("name")
                        val url = asset.optString("browser_download_url")
                        if (name.endsWith(".apk", ignoreCase = true) &&
                            url.startsWith("https://") &&
                            asset.optLong("size", 0L) > 0L
                        ) {
                            downloadUrl = url
                            break
                        }
                    }

                    if (version.isNotBlank() && downloadUrl != null &&
                        isNewerVersion(version, currentVersion)
                    ) {
                        UpdateInfo(
                            currentVersion,
                            version,
                            json.optString("body").ifBlank { "تحسينات وإصلاحات" },
                            downloadUrl
                        )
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
