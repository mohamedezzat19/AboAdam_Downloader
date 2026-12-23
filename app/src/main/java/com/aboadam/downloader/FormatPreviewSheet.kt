package com.aboadam.downloader

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.yausername.youtubedl_android.mapper.VideoInfo
import com.yausername.youtubedl_android.mapper.VideoFormat

object FormatPreviewSheet {
    fun show(context: Context, info: VideoInfo, onChoose: (String, String) -> Unit) {
        val dialog = BottomSheetDialog(context)
        fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
        fun color(attr: Int, fallback: Int) = MaterialColors.getColor(context, attr, fallback)
        val onSurface = color(com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val muted = color(com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY)
        val surface = color(com.google.android.material.R.attr.colorSurfaceContainerLow, Color.WHITE)
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(28))
            setBackgroundColor(color(com.google.android.material.R.attr.colorSurface, Color.WHITE))
        }
        body.addView(View(context).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(color(com.google.android.material.R.attr.colorOutlineVariant, Color.LTGRAY))
                cornerRadius = dp(3).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(16)
            }
        })
        body.addView(TextView(context).apply {
            text = info.title ?: "اختيار جودة التحميل"
            textSize = 18f
            setTextColor(onSurface)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 2
        })
        body.addView(TextView(context).apply {
            text = "اختار فيديو أو صوت، وبعدها ابدأ التحميل"
            textSize = 12f
            setTextColor(muted)
            setPadding(0, dp(5), 0, dp(14))
        })
        val formats = info.formats.orEmpty()
        val videoFormats = formats.filter {
            it.vcodec?.contains("none", true) != true && (it.height > 0 || !it.vcodec.isNullOrBlank())
        }.sortedWith(compareByDescending<VideoFormat> { it.height }.thenByDescending { it.tbr })
        val audioFormats = formats.filter {
            it.vcodec?.contains("none", true) == true && !it.acodec.isNullOrBlank()
        }.sortedByDescending { it.abr }
        fun formatLabel(f: VideoFormat): String {
            val quality = if (f.height > 0) "${f.height}p" else f.formatNote ?: f.format ?: "جودة تلقائية"
            val size = (if (f.fileSize > 0) f.fileSize else f.fileSizeApproximate)
                .takeIf { it > 0 }?.let { " • ${"%.1f".format(it / 1048576.0)} MB" }.orEmpty()
            val codec = f.ext?.uppercase()?.let { " • $it" }.orEmpty()
            return "${quality}${codec}${size}"
        }
        fun section(title: String, subtitle: String, group: RadioGroup, items: List<VideoFormat>, audio: Boolean) {
            val card = MaterialCardView(context).apply {
                radius = dp(18).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                strokeColor = color(com.google.android.material.R.attr.colorOutlineVariant, Color.LTGRAY)
                setCardBackgroundColor(surface)
            }
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            column.addView(TextView(context).apply {
                text = title
                textSize = 16f
                setTextColor(onSurface)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            column.addView(TextView(context).apply {
                text = subtitle
                textSize = 11f
                setTextColor(muted)
                setPadding(0, dp(2), 0, dp(8))
            })
            if (items.isEmpty()) {
                column.addView(TextView(context).apply {
                    text = if (audio) "لم يتم العثور على مسارات صوت منفصلة" else "لم يتم العثور على صيغ فيديو"
                    textSize = 13f
                    setTextColor(muted)
                    setPadding(0, dp(8), 0, dp(8))
                })
            } else {
                items.take(24).forEachIndexed { index, format ->
                    group.addView(RadioButton(context).apply {
                        id = View.generateViewId()
                        text = formatLabel(format)
                        textSize = 13f
                        setTextColor(onSurface)
                        minHeight = dp(44)
                        tag = if (!audio && format.acodec == "none")
                            "${format.formatId}+bestaudio/best" else format.formatId
                        if (index == 0) isChecked = true
                    })
                }
                column.addView(group)
            }
            card.addView(column)
            body.addView(card, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            })
        }
        val videoGroup = RadioGroup(context).apply { orientation = RadioGroup.VERTICAL }
        val audioGroup = RadioGroup(context).apply { orientation = RadioGroup.VERTICAL }
        section("الفيديو", "مرتبة من أعلى جودة إلى الأقل", videoGroup, videoFormats, false)
        section("الصوت", "مسارات الصوت فقط — منفصلة عن الفيديو", audioGroup, audioFormats, true)
        body.addView(MaterialButton(context).apply {
            text = "تنزيل الفيديو المحدد"
            isEnabled = videoFormats.isNotEmpty()
            setOnClickListener {
                val selected = videoGroup.findViewById<RadioButton>(videoGroup.checkedRadioButtonId)
                onChoose(selected?.tag as? String ?: "bestvideo+bestaudio/best", "video")
                dialog.dismiss()
            }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(2) })
        body.addView(MaterialButton(context).apply {
            text = "تنزيل الصوت MP3"
            isEnabled = audioFormats.isNotEmpty()
            setOnClickListener {
                val selected = audioGroup.findViewById<RadioButton>(audioGroup.checkedRadioButtonId)
                onChoose(selected?.tag as? String ?: "bestaudio/best", "mp3")
                dialog.dismiss()
            }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) })
        val scroll = ScrollView(context).apply { isFillViewport = true; addView(body) }
        dialog.setContentView(scroll)
        dialog.setOnShowListener {
            dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                (context.resources.displayMetrics.heightPixels * .86f).toInt())
        }
        dialog.show()
    }
}
