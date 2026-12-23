package com.aboadam.downloader

data class DownloadProgress(val percent: Int, val speed: String?, val eta: String?, val fragment: String?)

object ProgressParser {
    private val percentRegex = Regex("""(?<![\d.])(\d{1,3}(?:\.\d+)?)%""")
    private val fragmentRegex = Regex("""(?:frag(?:ment)?s?\s*)?(\d+)\s*/\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val speedRegex = Regex("""(?:at\s+)?([\d.]+\s*(?:KiB/s|MiB/s|GiB/s|KB/s|MB/s|GB/s))""", RegexOption.IGNORE_CASE)
    private val etaRegex = Regex("""ETA\s+([0-9:]+)""", RegexOption.IGNORE_CASE)

    fun parse(line: String, fallbackPercent: Float = 0f): DownloadProgress {
        val pct = percentRegex.find(line)?.groupValues?.get(1)?.toFloatOrNull() ?: fallbackPercent
        val frag = fragmentRegex.find(line)?.let { "\${it.groupValues[1]}/\${it.groupValues[2]}" }
        return DownloadProgress(
            pct.toInt().coerceIn(0, 100),
            speedRegex.find(line)?.groupValues?.get(1),
            etaRegex.find(line)?.groupValues?.get(1),
            frag
        )
    }
}
