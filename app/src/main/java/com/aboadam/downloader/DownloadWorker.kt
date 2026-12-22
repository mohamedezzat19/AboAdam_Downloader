package com.aboadam.downloader

import android.content.Context
import android.util.Log
import androidx.work.Worker
import androidx.work.WorkerParameters

class DownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return Result.failure()
        val mode = inputData.getString(KEY_MODE) ?: "video"

        return try {
            // TODO: Connect the Android-compatible yt-dlp and FFmpeg engine.
            // This scaffold currently verifies that the background job was queued;
            // it does not download or convert media yet.
            Log.d(TAG, "Download engine not configured. mode=$mode url=$url")
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Download task failed", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "AboAdamDownloader"
        const val KEY_URL = "url"
        const val KEY_MODE = "mode"
    }
}
