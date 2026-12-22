package com.aboadam.downloader

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DownloadDiagnostics {
    private const val FILE_NAME = "download-diagnostics.log"
    private val lock = Any()

    fun write(context: Context, message: String) {
        synchronized(lock) {
            runCatching {
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                File(context.filesDir, FILE_NAME).appendText("[$stamp] $message\\n")
            }
        }
    }

    fun read(context: Context): String =
        runCatching { File(context.filesDir, FILE_NAME).takeIf { it.exists() }?.readText().orEmpty() }
            .getOrDefault("لا توجد سجلات حتى الآن.")

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE_NAME).delete() }
    }
}
