package com.aboadam.downloader

import android.content.Context
import java.io.File

object CookiesManager {
    private const val FILE_NAME = "cookies.txt"
    fun file(context: Context) = File(context.noBackupFilesDir, FILE_NAME)
    fun read(context: Context): File? = file(context).takeIf { it.isFile && it.length() > 0L }
    fun write(context: Context, content: String) {
        val target = file(context)
        if (content.isBlank()) target.delete() else target.writeText(content)
    }
}
