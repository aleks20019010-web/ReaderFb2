package com.nightread.app.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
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
import com.nightread.app.data.BookmarkDatabase
import com.nightread.app.data.BookmarkEntity
import com.nightread.app.data.BookmarkSyncManager
import com.nightread.app.data.NoteColorHelper
import com.nightread.app.data.NoteEntity
import com.nightread.app.data.NoteExportHelper
import com.nightread.app.data.NoteManager
import com.nightread.app.data.SyncOutboxManager
import com.nightread.app.service.ProgressSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class QuotesFragment : Fragment() {

    private enum class TabMode {
        NOTES,
        BOOKMARKS
    }

    private lateinit var tabNotes: TextView
    private lateinit var tabBookmarks: TextView
    private lateinit var etSearch: EditText
    private lateinit var btnExport: MaterialButton
    private lateinit var layoutBookChips: LinearLayout
    private lateinit var scrollColorChips: View
    private lateinit var layoutColorChips: LinearLayout
    private lateinit var tvCount: TextView
    private lateinit var rvQuotes: RecyclerView
    private lateinit var layoutEmpty: View
    private lateinit var tvEmptyText: TextView

    private lateinit var notesAdapter: BookNoteAdapter
    private lateinit var bookmarksAdapter: BookBookmarkAdapter

    private var currentTab: TabMode = TabMode.NOTES
    private var allNotes: List<NoteEntity> = emptyList()
    private var filteredNotes: List<NoteEntity> = emptyList()
    private var allBookmarks: List<BookmarkEntity> = emptyList()
    private var filteredBookmarks: List<BookmarkEntity> = emptyList()
    private var selectedBookId: String? = null // null = all books
    private var selectedColorKey: String? = null // null = all colors
    private var searchQuery: String = ""

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_quotes, container, false)

        view.findViewById<ImageButton>(R.id.header_btn_left)?.setOnClickListener {
            (activity as? MainActivity)?.openDrawer()
        }
        view.findViewById<TextView>(R.id.header_title)?.text = getString(R.string.drawer_quotes)

        view.findViewById<LinearLayout>(R.id.header_actions)?.apply {
            visibility = View.VISIBLE
            removeAllViews()
            val dp = resources.displayMetrics.density
            val size = (32 * dp).toInt()
            val pad = (7 * dp).toInt()
            val btnGlobalSearch = ImageButton(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(size, size)
                setPadding(pad, pad, pad, pad)
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setImageResource(R.drawable.ic_action_search)
                imageTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#E5C07B"))
                setBackgroundResource(R.drawable.bg_glass_circle_action)
                contentDescription = "Глобальный поиск"
                setOnClickListener {
                    GlobalSearchBottomSheet.show(childFragmentManager, searchQuery)
                }
            }
            addView(btnGlobalSearch)
        }

        tabNotes = view.findViewById(R.id.tabQuotesNotes)
        tabBookmarks = view.findViewById(R.id.tabQuotesBookmarks)
        etSearch = view.findViewById(R.id.etQuotesSearch)
        btnExport = view.findViewById(R.id.btnExportQuotes)
        layoutBookChips = view.findViewById(R.id.layoutBookFilterChips)
        scrollColorChips = view.findViewById(R.id.scrollColorFilterChips)
        layoutColorChips = view.findViewById(R.id.layoutColorFilterChips)
        tvCount = view.findViewById(R.id.tvQuotesCount)
        rvQuotes = view.findViewById(R.id.rvAllQuotes)
        layoutEmpty = view.findViewById(R.id.layoutQuotesEmpty)
        tvEmptyText = view.findViewById(R.id.tvQuotesEmptyText)

        notesAdapter = BookNoteAdapter(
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

        bookmarksAdapter = BookBookmarkAdapter(
            themeKey = "dark",
            showBookTitle = true,
            onBookmarkClicked = { bookmark ->
                val ctx = context ?: return@BookBookmarkAdapter
                val intent = Intent(ctx, BookReaderActivity::class.java).apply {
                    putExtra("BOOK_SHA1", bookmark.bookSha1)
                    putExtra("NAVIGATE_TO_OFFSET", bookmark.charOffset)
                }
                startActivity(intent)
            },
            onBookmarkEditClicked = { bookmark ->
                showEditBookmarkDialog(bookmark)
            },
            onBookmarkDeleteClicked = { bookmark ->
                confirmAndDeleteBookmark(bookmark)
            },
            onBookmarkShareClicked = { bookmark ->
                shareBookmark(bookmark)
            },
            onBookmarkLongClicked = { bookmark ->
                showEditBookmarkDialog(bookmark)
            }
        )

        rvQuotes.layoutManager = LinearLayoutManager(requireContext())
        rvQuotes.adapter = notesAdapter

        tabNotes.setOnClickListener {
            if (currentTab != TabMode.NOTES) {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                switchTab(TabMode.NOTES)
            }
        }
        tabBookmarks.setOnClickListener {
            if (currentTab != TabMode.BOOKMARKS) {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                switchTab(TabMode.BOOKMARKS)
            }
        }

        val btnClearSearch = view.findViewById<ImageButton>(R.id.btnClearQuotesSearch)
        btnClearSearch?.setOnClickListener {
            etSearch.setText("")
        }
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                btnClearSearch?.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                applyFiltersAndRender()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnExport.setOnClickListener {
            if (currentTab != TabMode.NOTES) return@setOnClickListener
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
        updateTabUi()

        viewLifecycleOwner.lifecycleScope.launch {
            NoteManager(requireContext()).getAllNotes().collectLatest { notes ->
                allNotes = notes
                updateTabLabels()
                if (currentTab == TabMode.NOTES) {
                    if (selectedBookId != null && notes.none { it.bookId == selectedBookId }) {
                        selectedBookId = null
                    }
                    renderBookChips()
                    applyFiltersAndRender()
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            BookmarkDatabase.getDatabase(requireContext()).bookmarkDao().getAllBookmarksFlow().collectLatest { bookmarks ->
                allBookmarks = bookmarks
                updateTabLabels()
                if (currentTab == TabMode.BOOKMARKS) {
                    if (selectedBookId != null && bookmarks.none { it.bookSha1 == selectedBookId }) {
                        selectedBookId = null
                    }
                    renderBookChips()
                    applyFiltersAndRender()
                }
            }
        }

        return view
    }

    private fun switchTab(mode: TabMode) {
        currentTab = mode
        val activeHasBook = when (mode) {
            TabMode.NOTES -> selectedBookId == null || allNotes.any { it.bookId == selectedBookId }
            TabMode.BOOKMARKS -> selectedBookId == null || allBookmarks.any { it.bookSha1 == selectedBookId }
        }
        if (!activeHasBook) {
            selectedBookId = null
        }
        rvQuotes.adapter = if (mode == TabMode.NOTES) notesAdapter else bookmarksAdapter
        updateTabUi()
        renderBookChips()
        applyFiltersAndRender()
    }

    private fun updateTabLabels() {
        if (!::tabNotes.isInitialized || !::tabBookmarks.isInitialized) return
        val notesLabel = getString(R.string.quotes_tab_notes)
        val bmLabel = getString(R.string.quotes_tab_bookmarks)
        tabNotes.text = if (allNotes.isNotEmpty()) "$notesLabel (${allNotes.size})" else notesLabel
        tabBookmarks.text = if (allBookmarks.isNotEmpty()) "$bmLabel (${allBookmarks.size})" else bmLabel
    }

    private fun updateTabUi() {
        val density = resources.displayMetrics.density
        val gold = Color.parseColor("#E5C07B")
        val inactiveColor = Color.parseColor("#9AA4B2")
        val notesSelected = currentTab == TabMode.NOTES

        fun applyTabStyle(view: TextView, selected: Boolean) {
            if (selected) {
                view.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(Color.parseColor("#33E5C07B"))
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#73E5C07B"))
                }
                view.setTextColor(gold)
            } else {
                view.background = null
                view.setTextColor(inactiveColor)
            }
        }

        applyTabStyle(tabNotes, notesSelected)
        applyTabStyle(tabBookmarks, !notesSelected)
        updateTabLabels()

        scrollColorChips.visibility = if (notesSelected) View.VISIBLE else View.GONE
        btnExport.visibility = if (notesSelected) View.VISIBLE else View.GONE
        etSearch.hint = getString(
            if (notesSelected) R.string.quotes_search_hint else R.string.bookmarks_search_hint
        )
    }

    private fun renderBookChips() {
        if (!isAdded) return
        layoutBookChips.removeAllViews()

        val books = when (currentTab) {
            TabMode.NOTES -> allNotes
                .map { it.bookId to it.bookTitle.ifBlank { "Без названия" } }
            TabMode.BOOKMARKS -> allBookmarks
                .map { it.bookSha1 to it.bookTitle.ifBlank { "Без названия" } }
        }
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
        if (!isAdded) return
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
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#40E5C07B"))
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
        when (currentTab) {
            TabMode.NOTES -> {
                filteredNotes = allNotes.filter { note ->
                    val matchBook = selectedBookId == null || note.bookId == selectedBookId
                    val matchColor = selectedColorKey == null || NoteColorHelper.resolveTag(note.color).key == selectedColorKey
                    val matchQuery = query.isEmpty() ||
                        note.selectedText.lowercase().contains(query) ||
                        note.noteText.lowercase().contains(query) ||
                        note.bookTitle.lowercase().contains(query)
                    matchBook && matchColor && matchQuery
                }

                notesAdapter.submitList(filteredNotes)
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
            TabMode.BOOKMARKS -> {
                filteredBookmarks = allBookmarks.filter { bm ->
                    val matchBook = selectedBookId == null || bm.bookSha1 == selectedBookId
                    val pageLabel = "страница ${bm.pageIndex + 1}"
                    val matchQuery = query.isEmpty() ||
                        bm.bookTitle.lowercase().contains(query) ||
                        bm.snippet.lowercase().contains(query) ||
                        pageLabel.contains(query)
                    matchBook && matchQuery
                }

                bookmarksAdapter.submitList(filteredBookmarks)
                tvCount.text = "Найдено закладок: ${filteredBookmarks.size}"

                if (filteredBookmarks.isEmpty()) {
                    rvQuotes.visibility = View.GONE
                    layoutEmpty.visibility = View.VISIBLE
                    tvEmptyText.text = if (allBookmarks.isEmpty()) {
                        getString(R.string.bookmarks_empty_all)
                    } else {
                        getString(R.string.quotes_no_matches)
                    }
                } else {
                    rvQuotes.visibility = View.VISIBLE
                    layoutEmpty.visibility = View.GONE
                }
            }
        }
    }

    private fun confirmAndDeleteBookmark(bookmark: BookmarkEntity) {
        val ctx = context ?: return
        GlassDialogHelper.showDialog(
            context = ctx,
            title = "Удалить закладку?",
            message = "Вы действительно хотите удалить эту закладку?",
            iconRes = R.drawable.ic_action_delete,
            iconTint = GlassDialogHelper.DANGER,
            positiveText = "Удалить",
            positiveDestructive = true,
            onPositive = {
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    val db = BookmarkDatabase.getDatabase(ctx)
                    BookmarkSyncManager.markDeletedKey(
                        ctx,
                        BookmarkSyncManager.buildSyncKey(bookmark.bookTitle, bookmark.charOffset, bookmark.snippet)
                    )
                    if (bookmark.syncUuid.isBlank()) {
                        val ensuredUuid = BookmarkSyncManager.deterministicLegacyUuid(
                            bookmark.bookTitle,
                            bookmark.charOffset,
                            bookmark.snippet
                        )
                        db.bookmarkDao().updateSyncMetadata(bookmark.id, ensuredUuid, now)
                    }
                    db.bookmarkDao().softDeleteBookmarkById(bookmark.id, now)
                    SyncOutboxManager.markBookmarksDirty(ctx, now, bookmark.bookSha1)
                    ProgressSyncWorker.schedulePendingSync(ctx)
                    withContext(Dispatchers.Main) {
                        if (isAdded) {
                            CustomToast.show(ctx, "Закладка удалена")
                        }
                    }
                }
            },
            negativeText = "Отмена"
        )
    }

    private fun showEditBookmarkDialog(bookmark: BookmarkEntity) {
        val ctx = context ?: return
        val input = GlassDialogHelper.makeInput(
            context = ctx,
            initialText = bookmark.snippet,
            hint = "Текст закладки",
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            singleLine = false,
            minLines = 2,
            maxLines = 5
        )
        GlassDialogHelper.showDialog(
            context = ctx,
            title = "Редактировать закладку",
            iconRes = R.drawable.ic_bookmark,
            contentView = input,
            positiveText = "Сохранить",
            onPositive = {
                val updatedText = input.text.toString()
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val db = BookmarkDatabase.getDatabase(ctx)
                    val now = System.currentTimeMillis()
                    val ensuredUuid = bookmark.syncUuid.takeIf { it.isNotBlank() }
                        ?: BookmarkSyncManager.deterministicLegacyUuid(bookmark.bookTitle, bookmark.charOffset, bookmark.snippet)
                    BookmarkSyncManager.unmarkDeletedKey(
                        ctx,
                        BookmarkSyncManager.buildSyncKey(bookmark.bookTitle, bookmark.charOffset, updatedText)
                    )
                    val updated = bookmark.copy(
                        snippet = updatedText,
                        timestamp = now,
                        syncUuid = ensuredUuid,
                        updatedAt = now,
                        isDeleted = false
                    )
                    db.bookmarkDao().insertBookmark(updated)
                    SyncOutboxManager.markBookmarksDirty(ctx, now, bookmark.bookSha1)
                    ProgressSyncWorker.schedulePendingSync(ctx)
                    withContext(Dispatchers.Main) {
                        if (isAdded) {
                            CustomToast.show(ctx, "Закладка обновлена")
                        }
                    }
                }
            },
            negativeText = "Отмена"
        )
    }

    private fun shareBookmark(bookmark: BookmarkEntity) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Закладка из книги")
            val shareText = "Закладка из книги \"${bookmark.bookTitle}\" (Страница ${bookmark.pageIndex + 1}):\n\n${bookmark.snippet}"
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        startActivity(Intent.createChooser(shareIntent, "Поделиться закладкой"))
    }
}
