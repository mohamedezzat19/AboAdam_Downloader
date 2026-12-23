package com.aboadam.downloader

import android.content.Context
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.yausername.youtubedl_android.mapper.VideoInfo
import com.yausername.youtubedl_android.mapper.VideoFormat

object FormatPreviewSheet {
    fun show(context: Context, info: VideoInfo, onChoose: (String, String) -> Unit) {
        val dialog = BottomSheetDialog(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 32)
        }
        root.addView(TextView(context).apply {
            text = info.title ?: "معاينة الفيديو"
            textSize = 18f
        })
        root.addView(TextView(context).apply {
            text = "المدة: ${info.duration}s  •  الصيغ المتاحة من yt-dlp"
            textSize = 12f
        })
        val availableFormats = info.formats.orEmpty()
        val profile = PlatformConfig.resolveProfile(info.webpageUrl.orEmpty())
        if ((profile.requiresCookiesHint || availableFormats.size < 4) && CookiesManager.read(context) == null) {
            root.addView(TextView(context).apply {
                text = "ظهرت صيغ محدودة لهذه المنصة. استيراد cookies.txt من الإعدادات قد يتيح جودات إضافية إذا كان الحساب يملك صلاحية الوصول."
                textSize = 13f
                setPadding(0, 10, 0, 10)
                setTextColor(android.graphics.Color.rgb(255, 190, 120))
            })
        }
        val videoGroup = RadioGroup(context)
        val audioGroup = RadioGroup(context)
        val formats = info.formats.orEmpty()
        val videoFormats = formats.filter { it.vcodec?.contains("none", true) != true && (it.height > 0 || it.vcodec?.isNotBlank() == true) }
            .sortedByDescending { it.height }
        val audioFormats = formats.filter { it.vcodec == "none" || (it.acodec?.isNotBlank() == true && it.height == 0) }
            .sortedByDescending { it.abr }
        fun label(f: VideoFormat): String {
            val quality = if (f.height > 0) "${f.height}p" else f.formatNote ?: f.format ?: "جودة تلقائية"
            val size = (if (f.fileSize > 0) f.fileSize else f.fileSizeApproximate).takeIf { it > 0 }
                ?.let { " • ${"%.1f".format(it / 1048576.0)} MB" }.orEmpty()
            return "${f.formatId ?: "?"}  •  $quality${f.ext?.let { " • $it" } ?: ""}$size"
        }
        root.addView(TextView(context).apply { text = "الفيديو"; textSize = 16f })
        videoFormats.take(30).forEachIndexed { index, f ->
            videoGroup.addView(RadioButton(context).apply {
                id = ViewGroup.generateViewId()
                text = label(f)
                tag = if (f.acodec == "none") "${f.formatId}+bestaudio/best" else f.formatId
                if (index == 0) isChecked = true
            })
        }
        root.addView(videoGroup)
        root.addView(TextView(context).apply { text = "الصوت"; textSize = 16f })
        audioFormats.take(30).forEachIndexed { index, f ->
            audioGroup.addView(RadioButton(context).apply {
                id = ViewGroup.generateViewId()
                text = label(f)
                tag = f.formatId
                if (index == 0) isChecked = true
            })
        }
        root.addView(audioGroup)
        root.addView(Button(context).apply {
            text = "تنزيل الفيديو المحدد"
            setOnClickListener {
                val selected = videoGroup.findViewById<RadioButton>(videoGroup.checkedRadioButtonId)
                onChoose(selected?.tag as? String ?: "bestvideo+bestaudio/best", "video")
                dialog.dismiss()
            }
        })
        root.addView(Button(context).apply {
            text = "تنزيل الصوت المحدد (MP3)"
            setOnClickListener {
                val selected = audioGroup.findViewById<RadioButton>(audioGroup.checkedRadioButtonId)
                onChoose(selected?.tag as? String ?: "bestaudio/best", "mp3")
                dialog.dismiss()
            }
        })
        dialog.setContentView(root)
        dialog.show()
    }
}
