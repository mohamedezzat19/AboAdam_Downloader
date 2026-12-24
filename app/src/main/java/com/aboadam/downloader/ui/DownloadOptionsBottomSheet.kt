package com.aboadam.downloader.ui

import android.app.AlertDialog
import android.text.InputType
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aboadam.downloader.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.tabs.TabLayout
import com.yausername.youtubedl_android.mapper.VideoFormat

data class CapturedStreamOption(val url:String,val label:String,val type:Int,val format:String,val headers:Map<String,String>)

object DownloadOptionsBottomSheet {
    private data class FormatChoice(
        val label: String, val expression: String, val mode: String,
        val size: String, val codec: String, val ext: String,
        val sourceUrl:String?=null, val extraOptions:List<String> = emptyList()
    )

    fun show(
        context: android.content.Context,
        title: String,
        uploader: String,
        outputPath: String,
        videoFormats: List<VideoFormat>,
        audioFormats: List<VideoFormat>,
        initialTabIndex: Int = 1,
        sourcePageUrl:String,
        capturedFormats:List<CapturedStreamOption> = emptyList(),
        onDownloadSelected: (url:String,format: String, mode: String, options: Array<String>) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val content = LayoutInflater.from(context).inflate(R.layout.bottom_sheet_download, null, false)
        dialog.setContentView(content)
        content.findViewById<TextView>(R.id.tvMediaTitle).text = title.ifBlank { "عنوان غير متاح" }
        content.findViewById<TextView>(R.id.tvUploader).text = uploader.ifBlank { "غير معروف" }

        val tabs = content.findViewById<TabLayout>(R.id.tabModes)
        val list = content.findViewById<RecyclerView>(R.id.rvFormats)
        val start = content.findViewById<MaterialButton>(R.id.btnStartDownload)
        val container = content.findViewById<TextView>(R.id.tvContainer)
        val thumb = content.findViewById<Chip>(R.id.chipThumbnail)
        val chapters = content.findViewById<Chip>(R.id.chipChapters)
        val subtitles = content.findViewById<Chip>(R.id.chipSubtitles)
        val audio = content.findViewById<Chip>(R.id.chipAudio)
        val sponsor = content.findViewById<Chip>(R.id.chipSponsorBlock)
        val trim = content.findViewById<Chip>(R.id.chipTrim)
        list.layoutManager = GridLayoutManager(context, 2)
        list.setHasFixedSize(false)

        fun sizeText(f: VideoFormat): String {
            val bytes = if (f.fileSize > 0) f.fileSize else f.fileSizeApproximate
            return if (bytes > 0) String.format("%.1f MB", bytes / 1048576.0) else "الحجم غير محدد"
        }
        val videos = videoFormats.mapNotNull { f ->
            val id = f.formatId.orEmpty()
            if (id.isBlank()) null else {
                val quality = if (f.height > 0) "${f.height}p" else f.formatNote ?: f.format ?: "فيديو"
                val selector = if (f.acodec == "none") "$id+bestaudio/best" else id
                FormatChoice(quality, selector, "video", sizeText(f),
                    listOfNotNull(f.vcodec?.takeIf { it.isNotBlank() }, f.acodec?.takeIf { it.isNotBlank() }).joinToString(" + ").ifBlank { "Codec غير محدد" },
                    f.ext.orEmpty().uppercase().ifBlank { "AUTO" })
            }
        }.toMutableList().apply{capturedFormats.filter{it.type==1}.forEach{c->val h=c.headers.flatMap{(k,v)->listOf("--add-headers","$k: $v")};add(FormatChoice(c.label,c.format.ifBlank{"best"},"video","من الشبكة","Captured stream","STREAM",c.url,h))}}.sortedByDescending { it.label.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val audios = audioFormats.mapNotNull { f ->
            val id = f.formatId.orEmpty()
            if (id.isBlank()) null else {
                val quality = f.abr.takeIf { it > 0 }?.let { "${it.toInt()} kbps" } ?: f.formatNote ?: f.format ?: "صوت"
                FormatChoice(quality, id, "mp3", sizeText(f), f.acodec ?: "Codec غير محدد",
                    f.ext.orEmpty().uppercase().ifBlank { "AUDIO" })
            }
        }.toMutableList().apply{capturedFormats.filter{it.type==2}.forEach{c->val h=c.headers.flatMap{(k,v)->listOf("--add-headers","$k: $v")};add(FormatChoice(c.label,c.format.ifBlank{"bestaudio/best"},"mp3","من الشبكة","Captured audio","STREAM",c.url,h))}}.sortedByDescending { it.label.filter(Char::isDigit).toIntOrNull() ?: 0 }
        // Default command must always request the best video together with the best audio.
        val commands = listOf(
            FormatChoice("أفضل فيديو + أفضل صوت", "bestvideo+bestaudio/best", "video", "تلقائي", "AUTO", "AUTO"),
            FormatChoice("أفضل جودة متاحة", "bv*+ba/b", "video", "تلقائي", "AUTO", "AUTO"),
            FormatChoice("أفضل صوت متاح", "bestaudio/best", "mp3", "تلقائي", "AUTO", "AUTO")
        )
        var selected: FormatChoice? = null
        fun bindTab(index: Int) {
            val choices = when (index) {
                0 -> { container.text = "M4A / MP3"; audios }
                2 -> { container.text = "أوامر yt-dlp"; commands }
                else -> { container.text = "MP4 / WebM / MKV"; videos }
            }
            selected = choices.firstOrNull()
            list.adapter = FormatAdapter(choices) { selected = it }
            start.isEnabled = choices.isNotEmpty()
            start.text = if (index == 0) "تنزيل الصوت" else "تنزيل الفيديو"
        }
        tabs.addTab(tabs.newTab().setText("الصوت"))
        tabs.addTab(tabs.newTab().setText("الفيديو"))
        tabs.addTab(tabs.newTab().setText("الأوامر"))
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = bindTab(tab.position)
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = bindTab(tab.position)
        })
        val initial = initialTabIndex.coerceIn(0, 2)
        tabs.getTabAt(initial)?.select()
        bindTab(initial)

        var trimRange = ""
        trim.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                val field = EditText(context).apply {
                    hint = "00:00:10-00:01:30"
                    inputType = InputType.TYPE_CLASS_TEXT
                    setSingleLine(true)
                }
                AlertDialog.Builder(context).setTitle("تحديد جزء الفيديو")
                    .setMessage("اكتب البداية والنهاية بالصيغة ساعة:دقيقة:ثانية-ساعة:دقيقة:ثانية")
                    .setView(field)
                    .setPositiveButton("حفظ") { _, _ ->
                        val value = field.text.toString().trim()
                        if (value.matches(Regex("\\d{2}:\\d{2}:\\d{2}-\\d{2}:\\d{2}:\\d{2}"))) trimRange = value
                        else { trim.isChecked = false; trimRange = "" }
                    }
                    .setNegativeButton("إلغاء") { _, _ -> trim.isChecked = false; trimRange = "" }
                    .setOnCancelListener { trim.isChecked = false; trimRange = "" }
                    .show()
            } else trimRange = ""
        }
        start.setOnClickListener {
            val choice = selected ?: return@setOnClickListener
            val args = mutableListOf<String>().apply{addAll(choice.extraOptions)}
            if (thumb.isChecked) args += "--embed-thumbnail"
            if (chapters.isChecked) args += "--embed-chapters"
            if (subtitles.isChecked) { args += "--write-subs"; args += "--embed-subs" }
            if (audio.isChecked && choice.mode != "mp3") args += "--audio-multistreams"
            if (sponsor.isChecked) { args += "--sponsorblock-remove"; args += "all" }
            if (trim.isChecked && trimRange.isNotBlank()) {
                args += "--download-sections"
                args += "*${trimRange.substringBefore('-')}-${trimRange.substringAfter('-')}"
                args += "--force-keyframes-at-cuts"
            }
            onDownloadSelected(choice.sourceUrl ?: sourcePageUrl, choice.expression, choice.mode, args.toTypedArray())
            dialog.dismiss()
        }
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
            (context.resources.displayMetrics.heightPixels * 0.82f).toInt())
    }

    private class FormatAdapter(
        private val choices: List<FormatChoice>,
        private val onSelected: (FormatChoice) -> Unit
    ) : RecyclerView.Adapter<FormatAdapter.Holder>() {
        private var selectedPosition = 0
        class Holder(val card: MaterialCardView) : RecyclerView.ViewHolder(card)
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val card = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_format_card, parent, false) as MaterialCardView
            return Holder(card)
        }
        override fun getItemCount() = choices.size
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = choices[position]
            holder.card.findViewById<TextView>(R.id.tvFormatLabel).text = item.label
            holder.card.findViewById<TextView>(R.id.tvFormatSize).text = item.size
            holder.card.findViewById<TextView>(R.id.tvFormatCodec).text = item.codec
            holder.card.findViewById<TextView>(R.id.tvFormatExt).text = item.ext
            val active = position == selectedPosition
            holder.card.strokeColor = if (active) 0xFF72EFDD.toInt() else 0xFF2E446E.toInt()
            holder.card.setCardBackgroundColor(if (active) 0xFF22365E.toInt() else 0xFF192540.toInt())
            holder.card.setOnClickListener {
                val old = selectedPosition
                val current = holder.bindingAdapterPosition
                if (current == RecyclerView.NO_POSITION) return@setOnClickListener
                selectedPosition = current
                if (old >= 0) notifyItemChanged(old)
                notifyItemChanged(current)
                onSelected(choices[current])
            }
        }
    }
}
