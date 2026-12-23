package com.nightread.app.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.NoteColorHelper
import com.nightread.app.data.NoteEntity
import com.nightread.app.data.NoteExportHelper
import com.nightread.app.data.NoteManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class QuotesFragment : Fragment() {

    private lateinit var etSearch: EditText
    private lateinit var btnExport: MaterialButton
    private lateinit var layoutBookChips: LinearLayout
    private lateinit var layoutColorChips: LinearLayout
    private lateinit var tvCount: TextView
    private lateinit var rvQuotes: RecyclerView
    private lateinit var layoutEmpty: View
    private lateinit var tvEmptyText: TextView

    private lateinit var adapter: BookNoteAdapter

    private var allNotes: List<NoteEntity> = emptyList()
    private var filteredNotes: List<NoteEntity> = emptyList()
    private var selectedBookId: String? = null // null = all books
    private var selectedColorKey: String? = null // null = all colors
    private var searchQuery: String = ""

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_quotes, container, false)
        GalaxyBgHelper.applyBackground(view)

        view.findViewById<ImageButton>(R.id.header_btn_left)?.setOnClickListener {
            (activity as? MainActivity)?.openDrawer()
        }
        view.findViewById<TextView>(R.id.header_title)?.text = getString(R.string.drawer_quotes)

        view.findViewById<LinearLayout>(R.id.header_actions)?.apply {
            visibility = View.VISIBLE
            removeAllViews()
            val dp = resources.displayMetrics.density
            val size = (40 * dp).toInt()
            val btnGlobalSearch = ImageButton(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(size, size)
                setImageResource(R.drawable.ic_action_search)
                imageTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#E5C07B"))
                val outValue = android.util.TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
                setBackgroundResource(outValue.resourceId)
                contentDescription = "Глобальный поиск"
                setOnClickListener {
                    GlobalSearchBottomSheet.show(childFragmentManager, searchQuery)
                }
            }
            addView(btnGlobalSearch)
        }

        etSearch = view.findViewById(R.id.etQuotesSearch)
        btnExport = view.findViewById(R.id.btnExportQuotes)
        layoutBookChips = view.findViewById(R.id.layoutBookFilterChips)
        layoutColorChips = view.findViewById(R.id.layoutColorFilterChips)
        tvCount = view.findViewById(R.id.tvQuotesCount)
        rvQuotes = view.findViewById(R.id.rvAllQuotes)
        layoutEmpty = view.findViewById(R.id.layoutQuotesEmpty)
        tvEmptyText = view.findViewById(R.id.tvQuotesEmptyText)

        adapter = BookNoteAdapter(
            themeKey = "dark",
            showBookTitle = true,
            onNoteClicked = { note ->
                val ctx = context ?: return@BookNoteAdapter
                val intent = Intent(ctx, BookReaderActivity::class.java).apply {
                    putExtra("BOOK_SHA1", note.bookId)
                    putExtra("NAVIGATE_TO_OFFSET", note.charOffset)
                }
                startActivity(intent)
            },
            onNoteEditClicked = { note ->
                val ctx = context ?: return@BookNoteAdapter
                NoteActionDialogs.showEditNoteDialog(ctx, viewLifecycleOwner.lifecycleScope, note)
            },
            onNoteDeleteClicked = { note ->
                val ctx = context ?: return@BookNoteAdapter
                NoteActionDialogs.confirmAndDeleteNote(ctx, viewLifecycleOwner.lifecycleScope, note)
            },
            onNoteShareClicked = { note ->
                val ctx = context ?: return@BookNoteAdapter
                NoteActionDialogs.shareNote(ctx, note)
            }
        )
        rvQuotes.layoutManager = LinearLayoutManager(requireContext())
        rvQuotes.adapter = adapter

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                applyFiltersAndRender()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnExport.setOnClickListener {
            val ctx = context ?: return@setOnClickListener
            val selectedTitle = selectedBookId?.let { id ->
                allNotes.firstOrNull { it.bookId == id }?.bookTitle
            }
            val title = if (!selectedTitle.isNullOrBlank()) selectedTitle else getString(R.string.drawer_quotes)
            val fileBase = if (!selectedTitle.isNullOrBlank()) selectedTitle else "nightread_all"
            NoteExportHelper.showExportDialog(
                context = ctx,
                scope = viewLifecycleOwner.lifecycleScope,
                title = title,
                fileNameBase = fileBase,
                notes = filteredNotes,
                includeBookTitlePerNote = selectedBookId == null
            )
        }

        renderColorChips()

        viewLifecycleOwner.lifecycleScope.launch {
            NoteManager(requireContext()).getAllNotes().collectLatest { notes ->
                allNotes = notes
                if (selectedBookId != null && notes.none { it.bookId == selectedBookId }) {
                    selectedBookId = null
                }
                renderBookChips()
                applyFiltersAndRender()
            }
        }

        return view
    }

    private fun renderBookChips() {
        val ctx = context ?: return
        layoutBookChips.removeAllViews()

        val books = allNotes
            .map { it.bookId to it.bookTitle.ifBlank { "Без названия" } }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }

        layoutBookChips.addView(
            buildFilterChip(
                label = getString(R.string.quotes_filter_all_books),
                isSelected = selectedBookId == null,
                dotColor = null
            ) {
                selectedBookId = null
                renderBookChips()
                applyFiltersAndRender()
            }
        )

        books.forEach { (bookId, bookTitle) ->
            val shortTitle = if (bookTitle.length > 26) bookTitle.take(25) + "…" else bookTitle
            layoutBookChips.addView(
                buildFilterChip(
                    label = shortTitle,
                    isSelected = selectedBookId == bookId,
                    dotColor = null
                ) {
                    selectedBookId = bookId
                    renderBookChips()
                    applyFiltersAndRender()
                }
            )
        }
    }

    private fun renderColorChips() {
        val ctx = context ?: return
        layoutColorChips.removeAllViews()

        layoutColorChips.addView(
            buildFilterChip(
                label = getString(R.string.quotes_filter_all_colors),
                isSelected = selectedColorKey == null,
                dotColor = null
            ) {
                selectedColorKey = null
                renderColorChips()
                applyFiltersAndRender()
            }
        )

        NoteColorHelper.PALETTE.forEach { tag ->
            layoutColorChips.addView(
                buildFilterChip(
                    label = tag.label,
                    isSelected = selectedColorKey == tag.key,
                    dotColor = tag.colorInt
                ) {
                    selectedColorKey = tag.key
                    renderColorChips()
                    applyFiltersAndRender()
                }
            )
        }
    }

    private fun buildFilterChip(
        label: String,
        isSelected: Boolean,
        dotColor: Int?,
        onClick: () -> Unit
    ): View {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val gold = Color.parseColor("#E5C07B")

        val chip = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (12 * density).toInt(),
                (7 * density).toInt(),
                (12 * density).toInt(),
                (7 * density).toInt()
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (8 * density).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * density
                if (isSelected) {
                    setColor(Color.parseColor("#33E5C07B"))
                    setStroke((1.2f * density).toInt().coerceAtLeast(1), gold)
                } else {
                    setColor(Color.parseColor("#BF192236"))
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#59B0BEC5"))
                }
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }

        if (dotColor != null) {
            val dotSize = (10 * density).toInt()
            val dot = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    marginEnd = (6 * density).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotColor)
                }
            }
            chip.addView(dot)
        }

        val tv = TextView(ctx).apply {
            text = label
            textSize = 12.5f
            setTextColor(if (isSelected) gold else Color.parseColor("#D5DAE2"))
            maxLines = 1
        }
        chip.addView(tv)

        return chip
    }

    private fun applyFiltersAndRender() {
        val query = searchQuery.lowercase()
        filteredNotes = allNotes.filter { note ->
            val matchBook = selectedBookId == null || note.bookId == selectedBookId
            val matchColor = selectedColorKey == null || NoteColorHelper.resolveTag(note.color).key == selectedColorKey
            val matchQuery = query.isEmpty() ||
                note.selectedText.lowercase().contains(query) ||
                note.noteText.lowercase().contains(query) ||
                note.bookTitle.lowercase().contains(query)
            matchBook && matchColor && matchQuery
        }

        adapter.submitList(filteredNotes)
        tvCount.text = "Найдено записей: ${filteredNotes.size}"
        btnExport.isEnabled = filteredNotes.isNotEmpty()
        btnExport.alpha = if (filteredNotes.isNotEmpty()) 1f else 0.45f

        if (filteredNotes.isEmpty()) {
            rvQuotes.visibility = View.GONE
            layoutEmpty.visibility = View.VISIBLE
            tvEmptyText.text = if (allNotes.isEmpty()) {
                getString(R.string.quotes_empty)
            } else {
                getString(R.string.quotes_no_matches)
            }
        } else {
            rvQuotes.visibility = View.VISIBLE
            layoutEmpty.visibility = View.GONE
        }
    }
}
