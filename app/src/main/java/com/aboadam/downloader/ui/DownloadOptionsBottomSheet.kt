package com.aboadam.downloader.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aboadam.downloader.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.tabs.TabLayout
import com.yausername.youtubedl_android.mapper.VideoFormat

/**
 * A compact format picker backed by the real yt-dlp formats returned by VideoInfo.
 * The callback routes the selected yt-dlp format expression into MainActivity.startDownload.
 */
object DownloadOptionsBottomSheet {

    fun show(
        context: Context,
        title: String,
        videoFormats: List<VideoFormat>,
        audioFormats: List<VideoFormat>,
        initialTabIndex: Int = 1,
        onDownloadSelected: (format: String, mode: String) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val content = android.view.LayoutInflater.from(context)
            .inflate(R.layout.bottom_sheet_download, null, false)
        dialog.setContentView(content)

        val titleView = content.findViewById<TextView>(R.id.tvSheetTitle)
        val mediaTitle = content.findViewById<TextView>(R.id.tvMediaTitle)
        val tabs = content.findViewById<TabLayout>(R.id.tabModes)
        val list = content.findViewById<RecyclerView>(R.id.rvFormats)
        val start = content.findViewById<MaterialButton>(R.id.btnStartDownload)

        titleView.text = "تخصيص التنزيل"
        mediaTitle.text = title
        list.layoutManager = LinearLayoutManager(context)

        tabs.addTab(tabs.newTab().setText("الصوت"))
        tabs.addTab(tabs.newTab().setText("الفيديو"))
        tabs.addTab(tabs.newTab().setText("الأوامر"))

        val commands = listOf(
            FormatChoice("أفضل جودة متاحة", "bv*+ba/b", "video"),
            FormatChoice("أفضل فيديو مع الصوت", "bestvideo+bestaudio/best", "video"),
            FormatChoice("أفضل صوت متاح", "bestaudio/best", "mp3")
        )
        val videoChoices = videoFormats.map { format ->
            val quality = if (format.height > 0) "${format.height}p"
                else format.formatNote ?: format.format ?: "فيديو"
            val sizeBytes = (if (format.fileSize > 0) format.fileSize else format.fileSizeApproximate)
            val size = if (sizeBytes > 0) " • ${"%.1f".format(sizeBytes / 1048576.0)} MB" else ""
            val ext = format.ext?.uppercase()?.let { " • $it" }.orEmpty()
            val expression = if (format.acodec == "none")
                "${format.formatId}+bestaudio/best" else format.formatId
            FormatChoice("${quality}${ext}${size}", expression, "video")
        }
        val audioChoices = audioFormats.map { format ->
            val quality = format.abr.takeIf { it > 0 }?.let { "${it.toInt()} kbps" }
                ?: format.formatNote ?: format.format ?: "صوت"
            val sizeBytes = (if (format.fileSize > 0) format.fileSize else format.fileSizeApproximate)
            val size = if (sizeBytes > 0) " • ${"%.1f".format(sizeBytes / 1048576.0)} MB" else ""
            FormatChoice("${quality}${size}", format.formatId, "mp3")
        }

        var selected: FormatChoice? = null
        var currentMode = "video"

        fun bindTab(index: Int) {
            val choices = when (index) {
                0 -> { currentMode = "mp3"; audioChoices }
                2 -> { currentMode = "video"; commands }
                else -> { currentMode = "video"; videoChoices }
            }
            selected = choices.firstOrNull()
            list.adapter = ChoiceAdapter(choices) { choice -> selected = choice }
            start.isEnabled = choices.isNotEmpty()
            start.text = when (index) {
                0 -> "تنزيل الصوت"
                2 -> "تنفيذ الاختيار"
                else -> "تنزيل الفيديو"
            }
        }

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = bindTab(tab.position)
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = bindTab(tab.position)
        })
        val initial = initialTabIndex.coerceIn(0, 2)
        tabs.getTabAt(initial)?.select()
        bindTab(initial)

        start.setOnClickListener {
            val choice = selected ?: return@setOnClickListener
            onDownloadSelected(choice.expression, choice.mode)
            dialog.dismiss()
        }
        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (context.resources.displayMetrics.heightPixels * 0.78f).toInt()
        )
    }

    private data class FormatChoice(
        val label: String,
        val expression: String,
        val mode: String
    )

    private class ChoiceAdapter(
        private val choices: List<FormatChoice>,
        private val onSelected: (FormatChoice) -> Unit
    ) : RecyclerView.Adapter<ChoiceAdapter.Holder>() {
        private var selectedPosition = 0

        class Holder(val label: TextView) : RecyclerView.ViewHolder(label)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val density = parent.resources.displayMetrics.density
            val label = TextView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * density).toInt() }
                setPadding((16 * density).toInt(), (14 * density).toInt(),
                    (16 * density).toInt(), (14 * density).toInt())
                textSize = 14f
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setTextColor(Color.WHITE)
            }
            return Holder(label)
        }

        override fun getItemCount() = choices.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val choice = choices[position]
            val active = position == selectedPosition
            holder.label.text = choice.label
            holder.label.setTextColor(if (active) 0xFF72EFDD.toInt() else Color.WHITE)
            holder.label.setBackgroundColor(if (active) 0xFF263B63.toInt() else 0xFF192540.toInt())
            holder.label.setOnClickListener {
                val previous = selectedPosition
                val clicked = holder.bindingAdapterPosition
                if (clicked == RecyclerView.NO_POSITION) return@setOnClickListener
                selectedPosition = clicked
                if (previous >= 0) notifyItemChanged(previous)
                notifyItemChanged(selectedPosition)
                onSelected(choice)
            }
        }
    }
}
