package com.aboadam.downloader

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL

object EngineVersionHelper {
    fun get(context: Context): String =
        runCatching { YoutubeDL.versionName(context)?.takeIf { it.isNotBlank() } ?: "غير معروف" }
            .getOrDefault("غير معروف")
}
