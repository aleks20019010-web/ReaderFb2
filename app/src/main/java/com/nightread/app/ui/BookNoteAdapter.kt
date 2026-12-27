package com.nightread.app.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.nightread.app.R
import com.nightread.app.data.NoteEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BookNoteAdapter(
    private val themeKey: String = "dark",
    private val showBookTitle: Boolean = false,
    private val onNoteClicked: (NoteEntity) -> Unit,
    private val onNoteEditClicked: (NoteEntity) -> Unit,
    private val onNoteDeleteClicked: (NoteEntity) -> Unit,
    private val onNoteShareClicked: (NoteEntity) -> Unit,
    private val onNoteLongClicked: (NoteEntity) -> Unit = onNoteDeleteClicked
) : RecyclerView.Adapter<BookNoteAdapter.ViewHolder>() {

    private var list: List<NoteEntity> = emptyList()
    private val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

    fun submitList(newList: List<NoteEntity>) {
        val oldList = list
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldList.size
            override fun getNewListSize(): Int = newList.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldList[oldItemPosition].id == newList[newItemPosition].id
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                oldList[oldItemPosition] == newList[newItemPosition]
        })
        list = newList
        diff.dispatchUpdatesTo(this)
    }

    fun getNoteAt(position: Int): NoteEntity? = list.getOrNull(position)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_book_note, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(list[position])
    }

    override fun getItemCount(): Int = list.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val viewNoteColor: View = itemView.findViewById(R.id.viewNoteColor)
        private val tvSelectedText: TextView = itemView.findViewById(R.id.tvSelectedText)
        private val tvNoteTimestamp: TextView = itemView.findViewById(R.id.tvNoteTimestamp)
        private val tvNoteText: TextView = itemView.findViewById(R.id.tvNoteText)
        private val btnShareNote: ImageButton = itemView.findViewById(R.id.btnShareNote)
        private val btnEditNote: ImageButton = itemView.findViewById(R.id.btnEditNote)
        private val btnDeleteNote: ImageButton = itemView.findViewById(R.id.btnDeleteNote)

        fun bind(note: NoteEntity) {
            val quote = note.selectedText.trim()
            tvSelectedText.text = if (quote.isNotEmpty()) "«$quote»" else "Заметка"
            val dateLabel = dateFormat.format(Date(note.timestamp))
            tvNoteTimestamp.text = if (showBookTitle && note.bookTitle.isNotBlank()) {
                "${note.bookTitle} • $dateLabel"
            } else {
                dateLabel
            }

            val body = note.noteText.trim()
            if (body.isNotEmpty()) {
                tvNoteText.visibility = View.VISIBLE
                tvNoteText.text = body
            } else {
                tvNoteText.visibility = View.GONE
            }

            val itemBgHex: String
            val textPrimaryHex: String
            val textSecondaryHex: String

            when (themeKey) {
                "light", "beige" -> {
                    itemBgHex = "#EFE9E2"
                    textPrimaryHex = "#2C3E50"
                    textSecondaryHex = "#5A6570"
                }
                "sepia", "sepia_contrast" -> {
                    itemBgHex = "#EADCB9"
                    textPrimaryHex = "#5B3A29"
                    textSecondaryHex = "#7A5B4B"
                }
                "contrast" -> {
                    itemBgHex = "#1A1A1A"
                    textPrimaryHex = "#FFFFFF"
                    textSecondaryHex = "#CCCCCC"
                }
                else -> {
                    itemBgHex = "#D4192236"
                    textPrimaryHex = "#F1F5F9"
                    textSecondaryHex = "#94A3B8"
                }
            }

            val itemBgColor = Color.parseColor(itemBgHex)
            val textPrimaryColor = Color.parseColor(textPrimaryHex)
            val textSecondaryColor = Color.parseColor(textSecondaryHex)

            itemView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(itemBgColor)
                setStroke(1, Color.parseColor("#59B0BEC5"))
            }

            viewNoteColor.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6f
                setColor(if (note.color != 0) note.color else Color.parseColor("#E5C07B"))
            }

            tvSelectedText.setTextColor(textPrimaryColor)
            tvNoteTimestamp.setTextColor(textSecondaryColor)
            tvNoteText.setTextColor(textPrimaryColor)
            tvNoteText.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f
                setColor(
                    Color.parseColor(
                        when (themeKey) {
                            "light", "beige" -> "#0D000000"
                            "sepia", "sepia_contrast" -> "#0A000000"
                            "contrast" -> "#22FFFFFF"
                            else -> "#14FFFFFF"
                        }
                    )
                )
            }

            val isContrast = themeKey == "contrast"
            val isLightLike = themeKey == "light" || themeKey == "beige" || themeKey == "sepia" || themeKey == "sepia_contrast"
            if (isLightLike) {
                val lightBtnBg = {
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#14000000"))
                    }
                }
                btnShareNote.background = lightBtnBg()
                btnEditNote.background = lightBtnBg()
                btnDeleteNote.background = lightBtnBg()
            } else {
                btnShareNote.setBackgroundResource(R.drawable.bg_glass_circle_action)
                btnEditNote.setBackgroundResource(R.drawable.bg_glass_circle_action)
                btnDeleteNote.setBackgroundResource(R.drawable.bg_glass_circle_action)
            }
            btnShareNote.imageTintList = ColorStateList.valueOf(
                when {
                    isContrast -> Color.WHITE
                    isLightLike -> textSecondaryColor
                    else -> Color.parseColor("#E2E8F0")
                }
            )
            btnEditNote.imageTintList = ColorStateList.valueOf(
                when {
                    isContrast -> Color.WHITE
                    isLightLike -> Color.parseColor("#B5893D")
                    else -> Color.parseColor("#E5C07B")
                }
            )
            btnDeleteNote.imageTintList = ColorStateList.valueOf(
                when {
                    isContrast -> Color.WHITE
                    isLightLike -> Color.parseColor("#C65353")
                    else -> Color.parseColor("#E57373")
                }
            )

            itemView.setOnClickListener { onNoteClicked(note) }
            itemView.setOnLongClickListener {
                onNoteLongClicked(note)
                true
            }
            btnShareNote.setOnClickListener { onNoteShareClicked(note) }
            btnEditNote.setOnClickListener { onNoteEditClicked(note) }
            btnDeleteNote.setOnClickListener { onNoteDeleteClicked(note) }
        }
    }
}
