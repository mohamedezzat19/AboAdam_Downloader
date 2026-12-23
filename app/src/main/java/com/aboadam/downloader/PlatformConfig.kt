package com.aboadam.downloader

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.net.URI
import java.util.Locale

data class PlatformProfile(
    val name: String,
    val referer: String? = null,
    val userAgent: String? = null,
    val extractorArgs: String? = null,
    val requiresCookiesHint: Boolean = false
)

object PlatformConfig {
    fun resolveProfile(url: String): PlatformProfile {
        val host = runCatching { URI(url).host?.lowercase(Locale.ROOT).orEmpty() }
            .getOrDefault(url.lowercase(Locale.ROOT)).removePrefix("www.")
        return when {
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> PlatformProfile(
                "TikTok", referer = "https://www.tiktok.com/",
                userAgent = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36",
                requiresCookiesHint = true
            )
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" || host == "fb.gg" ->
                PlatformProfile("Facebook", referer = "https://www.facebook.com/", requiresCookiesHint = true)
            host == "instagram.com" || host.endsWith(".instagram.com") ->
                PlatformProfile("Instagram", referer = "https://www.instagram.com/", requiresCookiesHint = true)
            host == "x.com" || host.endsWith(".x.com") || host == "twitter.com" || host.endsWith(".twitter.com") ->
                PlatformProfile("X / Twitter", referer = "https://x.com/", requiresCookiesHint = true)
            host == "threads.net" || host.endsWith(".threads.net") || host == "threads.com" || host.endsWith(".threads.com") ->
                PlatformProfile("Threads", referer = "https://www.threads.net/", requiresCookiesHint = true)
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" ->
                PlatformProfile("YouTube", extractorArgs = "youtube:player_client=tv_embedded,web_safari,android_sdkless", requiresCookiesHint = true)
            host == "soundcloud.com" || host.endsWith(".soundcloud.com") ->
                PlatformProfile("SoundCloud", referer = "https://soundcloud.com/")
            host == "vimeo.com" || host.endsWith(".vimeo.com") ->
                PlatformProfile("Vimeo", referer = "https://vimeo.com/")
            host == "reddit.com" || host.endsWith(".reddit.com") || host == "redd.it" ->
                PlatformProfile("Reddit", referer = "https://www.reddit.com/", requiresCookiesHint = true)
            else -> PlatformProfile("Universal (yt-dlp)")
        }
    }

    fun cookiesFile(context: Context) = CookiesManager.file(context)

    fun applyTo(request: YoutubeDLRequest, url: String, context: Context, includeDownloadDefaults: Boolean) {
        val profile = resolveProfile(url)
        cookiesFile(context).takeIf { it.isFile && it.length() > 0L }
            ?.let { request.addOption("--cookies", it.absolutePath) }
        profile.referer?.let { request.addOption("--referer", it) }
        profile.userAgent?.let { request.addOption("--user-agent", it) }
        profile.extractorArgs?.let { request.addOption("--extractor-args", it) }
        if (includeDownloadDefaults) {
            request.addOption("--no-playlist")
            request.addOption("--geo-bypass")
        }
    }
}
