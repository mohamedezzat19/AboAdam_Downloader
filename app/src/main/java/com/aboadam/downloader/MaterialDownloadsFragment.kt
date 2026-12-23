package com.aboadam.downloader

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.LinearProgressIndicator

class MaterialDownloadsFragment : Fragment() {
    private var list: LinearLayout? = null
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun color(attr: Int, fallback: Int) =
        MaterialColors.getColor(requireContext(), attr, fallback)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val ctx = requireContext()
        val scroll = ScrollView(ctx).apply { isFillViewport = true }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(24))
        }
        scroll.addView(root)
        root.addView(TextView(ctx).apply {
            text = "التحميلات"
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(color(com.google.android.material.R.attr.colorOnSurface, android.graphics.Color.BLACK))
        })
        root.addView(TextView(ctx).apply {
            text = "تابع السرعة والتقدم والوقت المتبقي لكل ملف"
            textSize = 13f
            alpha = .75f
            setPadding(0, dp(4), 0, dp(12))
        })
        val items = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        list = items
        root.addView(items)
        WorkManager.getInstance(ctx).getWorkInfosByTagLiveData(DownloadWorker.TAG_DOWNLOAD)
            .observe(viewLifecycleOwner) { infos -> render(infos) }
        return scroll
    }

    private fun render(infos: List<WorkInfo>) {
        val ctx = context ?: return
        val target = list ?: return
        target.removeAllViews()
        val active = infos.filter { !it.state.isFinished }
        if (active.isEmpty()) target.addView(TextView(ctx).apply {
            text = "لا توجد تنزيلات نشطة حاليًا"
            setPadding(dp(8), dp(12), dp(8), dp(16))
            alpha = .7f
        })
        active.forEach { work ->
            val progress = work.progress.getInt("progress", 0).coerceIn(0, 100)
            val speed = work.progress.getString("speed").orEmpty()
            val eta = work.progress.getString("eta").orEmpty()
            val card = MaterialCardView(ctx).apply {
                radius = dp(18).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                strokeColor = color(com.google.android.material.R.attr.colorOutlineVariant, android.graphics.Color.LTGRAY)
                setCardBackgroundColor(color(com.google.android.material.R.attr.colorSurfaceContainerLow, android.graphics.Color.WHITE))
            }
            val column = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            column.addView(TextView(ctx).apply {
                text = when (work.state) {
                    WorkInfo.State.RUNNING -> "جارٍ التحميل"
                    WorkInfo.State.ENQUEUED -> "في قائمة الانتظار"
                    WorkInfo.State.BLOCKED -> "بانتظار مهمة أخرى"
                    else -> work.state.name
                }
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            val bar = LinearProgressIndicator(ctx).apply {
                isIndeterminate = progress == 0 && work.state == WorkInfo.State.RUNNING
                if (!isIndeterminate) setProgressCompat(progress, false)
                layoutParams = LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(10); bottomMargin = dp(8) }
            }
            column.addView(bar)
            column.addView(TextView(ctx).apply {
                text = buildString {
                    append("$progress%")
                    if (speed.isNotBlank()) append("  •  $speed")
                    if (eta.isNotBlank()) append("  •  متبقي $eta")
                }
                textSize = 12f
                alpha = .8f
            })
            column.addView(MaterialButton(ctx).apply {
                text = "إلغاء التحميل"
                setOnClickListener { (activity as? MainActivity)?.cancelDownload(work.id.toString()) }
            })
            card.addView(column)
            target.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        target.addView(TextView(ctx).apply {
            text = "السجل المكتمل"
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(16), 0, dp(8))
        })
        HistoryStore.all(ctx).forEach { item ->
            val uri = item.optString("uri")
            val mime = item.optString("mime", "application/octet-stream")
            val row = MaterialCardView(ctx).apply {
                radius = dp(16).toFloat()
                cardElevation = 0f
                setCardBackgroundColor(color(com.google.android.material.R.attr.colorSurfaceContainerLow, android.graphics.Color.WHITE))
            }
            val content = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(8), dp(8))
            }
            content.addView(TextView(ctx).apply {
                text = "${item.optString("title")}\n${item.optLong("size") / 1048576} MB"
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            content.addView(MaterialButton(ctx).apply {
                text = "فتح"
                setOnClickListener { (activity as? MainActivity)?.openFile(uri, mime) }
            })
            row.addView(content)
            target.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }
}
