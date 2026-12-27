package com.nightread.app.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.nightread.app.R
import com.nightread.app.data.BookmarkEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BookBookmarkAdapter(
    private val themeKey: String,
    private val onBookmarkClicked: (BookmarkEntity) -> Unit,
    private val onBookmarkDeleteClicked: (BookmarkEntity) -> Unit,
    private val onBookmarkLongClicked: (BookmarkEntity) -> Unit = {},
    private val onBookmarkEditClicked: (BookmarkEntity) -> Unit = {},
    private val onBookmarkShareClicked: (BookmarkEntity) -> Unit = {},
    private val showBookTitle: Boolean = false
) : RecyclerView.Adapter<BookBookmarkAdapter.ViewHolder>() {

    private var list: List<BookmarkEntity> = emptyList()
    private val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

    fun submitList(newList: List<BookmarkEntity>) {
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

    fun getBookmarkAt(position: Int): BookmarkEntity? {
        return list.getOrNull(position)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_book_bookmark, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(list[position])
    }

    override fun getItemCount(): Int = list.size

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivIcon)
        private val tvBookTitle: TextView? = itemView.findViewById(R.id.tvBookTitle)
        private val tvPageNumber: TextView = itemView.findViewById(R.id.tvPageNumber)
        private val tvTimestamp: TextView = itemView.findViewById(R.id.tvTimestamp)
        private val btnShare: ImageButton = itemView.findViewById(R.id.btnShare)
        private val btnEdit: ImageButton = itemView.findViewById(R.id.btnEdit)
        private val btnDelete: ImageButton = itemView.findViewById(R.id.btnDelete)
        private val tvSnippet: TextView = itemView.findViewById(R.id.tvSnippet)

        fun bind(bookmark: BookmarkEntity) {
            if (showBookTitle && bookmark.bookTitle.isNotBlank()) {
                tvBookTitle?.visibility = View.VISIBLE
                tvBookTitle?.text = bookmark.bookTitle
            } else {
                tvBookTitle?.visibility = View.GONE
            }
            tvPageNumber.text = "Страница ${bookmark.pageIndex + 1}"
            
            val dateStr = dateFormat.format(Date(bookmark.timestamp))
            tvTimestamp.text = dateStr
            
            tvSnippet.text = bookmark.snippet.trim().ifEmpty { "(Пустая страница)" }

            // Theme colors mapping
            val cardBgHex: String
            val itemBgHex: String
            val accentHex: String
            val textPrimaryHex: String
            val textSecondaryHex: String

            when (themeKey) {
                "light", "beige" -> {
                    cardBgHex = "#FAF6F0"
                    itemBgHex = "#EFE9E2"
                    accentHex = "#D35400"
                    textPrimaryHex = "#2C3E50"
                    textSecondaryHex = "#7F8C8D"
                }
                "sepia", "sepia_contrast" -> {
                    cardBgHex = "#F4ECD8"
                    itemBgHex = "#EADCB9"
                    accentHex = "#B5893D"
                    textPrimaryHex = "#5B3A29"
                    textSecondaryHex = "#8F7365"
                }
                "contrast" -> {
                    cardBgHex = "#000000"
                    itemBgHex = "#141A28"
                    accentHex = "#E5C07B"
                    textPrimaryHex = "#FFFFFF"
                    textSecondaryHex = "#94A3B8"
                }
                else -> { // "dark"
                    cardBgHex = "#141B2D"
                    itemBgHex = "#CC192236"
                    accentHex = "#E5C07B"
                    textPrimaryHex = "#F1F5F9"
                    textSecondaryHex = "#94A3B8"
                }
            }

            val itemBgColor = Color.parseColor(itemBgHex)
            val accentColor = Color.parseColor(accentHex)
            val textPrimaryColor = Color.parseColor(textPrimaryHex)
            val textSecondaryColor = Color.parseColor(textSecondaryHex)
            val density = itemView.resources.displayMetrics.density

            // Stylize the item container with appropriate colors
            val containerBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(itemBgColor)
                if (themeKey != "light" && themeKey != "beige" && themeKey != "sepia" && themeKey != "sepia_contrast") {
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#59B0BEC5"))
                }
            }
            itemView.background = containerBg

            // Apply text colors
            tvBookTitle?.setTextColor(accentColor)
            tvPageNumber.setTextColor(textPrimaryColor)
            tvTimestamp.setTextColor(textSecondaryColor)
            tvSnippet.setTextColor(textSecondaryColor)

            // Styled background for snippet
            val snippetBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f
                setColor(Color.parseColor(when (themeKey) {
                    "light", "beige" -> "#0D000000"
                    "sepia", "sepia_contrast" -> "#0A000000"
                    "contrast" -> "#22ffffff"
                    else -> "#15ffffff"
                }))
            }
            tvSnippet.background = snippetBg

            // Tint icons & adapt circular button surface to reading theme
            val isContrast = themeKey == "contrast"
            val isLightLike = themeKey == "light" || themeKey == "beige" || themeKey == "sepia" || themeKey == "sepia_contrast"
            if (isLightLike) {
                val lightBtnBg = {
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#14000000"))
                    }
                }
                btnShare.background = lightBtnBg()
                btnEdit.background = lightBtnBg()
                btnDelete.background = lightBtnBg()
            } else {
                btnShare.setBackgroundResource(R.drawable.bg_glass_circle_action)
                btnEdit.setBackgroundResource(R.drawable.bg_glass_circle_action)
                btnDelete.setBackgroundResource(R.drawable.bg_glass_circle_action)
            }
            ivIcon.imageTintList = ColorStateList.valueOf(accentColor)
            btnShare.imageTintList = ColorStateList.valueOf(
                when {
                    isContrast -> Color.WHITE
                    isLightLike -> textSecondaryColor
                    else -> Color.parseColor("#E2E8F0")
                }
            )
            btnEdit.imageTintList = ColorStateList.valueOf(
                when {
                    isContrast -> Color.WHITE
                    isLightLike -> Color.parseColor("#B5893D")
                    else -> Color.parseColor("#E5C07B")
                }
            )
            btnDelete.imageTintList = ColorStateList.valueOf(
                when {
                    isContrast -> Color.WHITE
                    isLightLike -> Color.parseColor("#C65353")
                    else -> Color.parseColor("#E57373")
                }
            )

            itemView.setOnClickListener {
                onBookmarkClicked(bookmark)
            }

            itemView.setOnLongClickListener {
                onBookmarkLongClicked(bookmark)
                true
            }

            btnShare.setOnClickListener {
                onBookmarkShareClicked(bookmark)
            }

            btnEdit.setOnClickListener {
                onBookmarkEditClicked(bookmark)
            }

            btnDelete.setOnClickListener {
                onBookmarkDeleteClicked(bookmark)
            }
        }
    }
}
