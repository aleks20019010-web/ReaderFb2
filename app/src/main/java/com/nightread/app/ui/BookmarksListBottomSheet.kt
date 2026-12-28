package com.nightread.app.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.BookmarkDatabase
import com.nightread.app.data.BookmarkEntity
import com.nightread.app.data.NoteEntity
import com.nightread.app.data.NoteManager
import com.nightread.app.data.SettingsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BookmarksListBottomSheet : DialogFragment() {

    private lateinit var rvBookmarks: RecyclerView
    private lateinit var rvNotesSheet: RecyclerView
    private lateinit var rvPositions: RecyclerView
    private lateinit var layoutEmptyState: View
    private lateinit var tvEmptyTitle: TextView
    private lateinit var tvEmptyMessage: TextView
    private lateinit var ivEmptyIcon: ImageView
    private lateinit var dragHandle: View
    private lateinit var tvBookmarksTitle: TextView
    private lateinit var btnClose: ImageButton
    private lateinit var dividerTop: View
    private lateinit var llTabSwitcher: LinearLayout
    private lateinit var tabBookmarks: TextView
    private lateinit var tabNotes: TextView
    private lateinit var tabPositions: TextView
    private lateinit var etSearchBookmarks: android.widget.EditText
    private lateinit var scrollColorFilters: android.widget.HorizontalScrollView
    private lateinit var containerColorFilters: LinearLayout

    private lateinit var bookmarkAdapter: BookBookmarkAdapter
    private lateinit var noteAdapter: BookNoteAdapter
    private lateinit var positionAdapter: BookPositionAdapter

    private var allBookmarks: List<BookmarkEntity> = emptyList()
    private var allNotes: List<NoteEntity> = emptyList()
    private var allPositions: List<com.nightread.app.data.ProgressHistoryPoint> = emptyList()
    private var selectedTab: Int = TAB_BOOKMARKS
    private var selectedColorFilter: Int? = null
    private var bookSha1: String = ""
    private var activeTheme: String = "dark"

    companion object {
        private const val TAB_BOOKMARKS = 0
        private const val TAB_NOTES = 1
        private const val TAB_POSITIONS = 2

        fun newInstance(bookSha1: String, initialTab: Int = TAB_BOOKMARKS): BookmarksListBottomSheet {
            val fragment = BookmarksListBottomSheet()
            val args = Bundle()
            args.putString("BOOK_SHA1", bookSha1)
            args.putInt("INITIAL_TAB", initialTab)
            fragment.arguments = args
            return fragment
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NORMAL, R.style.SettingsDialogStyle)
        bookSha1 = arguments?.getString("BOOK_SHA1") ?: ""
        selectedTab = arguments?.getInt("INITIAL_TAB", TAB_BOOKMARKS) ?: TAB_BOOKMARKS
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.bottom_sheet_bookmarks_list, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        dialog?.setCanceledOnTouchOutside(true)

        val context = requireContext()
        activeTheme = SettingsManager.getReadingTheme(context)

        rvBookmarks = view.findViewById(R.id.rvBookmarks)
        rvNotesSheet = view.findViewById(R.id.rvNotesSheet)
        rvPositions = view.findViewById(R.id.rvPositions)
        layoutEmptyState = view.findViewById(R.id.layoutEmptyState)
        tvEmptyTitle = view.findViewById(R.id.tvEmptyTitle)
        tvEmptyMessage = view.findViewById(R.id.tvEmptyMessage)
        ivEmptyIcon = view.findViewById(R.id.ivEmptyIcon)
        dragHandle = view.findViewById(R.id.dragHandle)
        tvBookmarksTitle = view.findViewById(R.id.tvBookmarksTitle)
        btnClose = view.findViewById(R.id.btnClose)
        dividerTop = view.findViewById(R.id.dividerTop)
        llTabSwitcher = view.findViewById(R.id.llTabSwitcher)
        tabBookmarks = view.findViewById(R.id.tabBookmarks)
        tabNotes = view.findViewById(R.id.tabNotes)
        tabPositions = view.findViewById(R.id.tabPositions)
        etSearchBookmarks = view.findViewById(R.id.etSearchBookmarks)
        scrollColorFilters = view.findViewById(R.id.scrollColorFilters)
        containerColorFilters = view.findViewById(R.id.containerColorFilters)

        btnClose.setOnClickListener { dismiss() }

        rvBookmarks.layoutManager = LinearLayoutManager(context)
        bookmarkAdapter = BookBookmarkAdapter(
            themeKey = activeTheme,
            onBookmarkClicked = { bookmark ->
                val resolved = resolveOffsetForBook(bookmark.bookSha1, bookmark.charOffset, 0, bookmark.anchorSnippet)
                navigateInReader(bookmark.bookSha1, resolved)
            },
            onBookmarkDeleteClicked = { bookmark -> confirmAndDeleteBookmark(bookmark) },
            onBookmarkLongClicked = { bookmark -> confirmAndDeleteBookmark(bookmark) },
            onBookmarkEditClicked = { bookmark -> showEditBookmarkDialog(bookmark) },
            onBookmarkShareClicked = { bookmark -> shareBookmark(bookmark) }
        )
        rvBookmarks.adapter = bookmarkAdapter

        rvNotesSheet.layoutManager = LinearLayoutManager(context)
        noteAdapter = BookNoteAdapter(
            themeKey = activeTheme,
            onNoteClicked = { note ->
                val resolved = resolveOffsetForBook(note.bookId, note.charOffset, 0, note.anchorSnippet.ifBlank { note.selectedText })
                navigateInReader(note.bookId, resolved)
            },
            onNoteEditClicked = { note ->
                NoteActionDialogs.showEditNoteDialog(requireContext(), lifecycleScope, note)
            },
            onNoteDeleteClicked = { note ->
                NoteActionDialogs.confirmAndDeleteNote(requireContext(), lifecycleScope, note)
            },
            onNoteShareClicked = { note ->
                NoteActionDialogs.shareNote(requireContext(), note)
            }
        )
        rvNotesSheet.adapter = noteAdapter

        rvPositions.layoutManager = LinearLayoutManager(context)
        positionAdapter = BookPositionAdapter { pt ->
            val resolved = resolveOffsetForBook(bookSha1, pt.charOffset, pt.totalChars, pt.anchorSnippet)
            navigateInReader(bookSha1, resolved)
        }
        rvPositions.adapter = positionAdapter

        tabBookmarks.setOnClickListener {
            if (selectedTab != TAB_BOOKMARKS) {
                selectedTab = TAB_BOOKMARKS
                updateTabUi()
                refreshVisibleList()
            }
        }
        tabNotes.setOnClickListener {
            if (selectedTab != TAB_NOTES) {
                selectedTab = TAB_NOTES
                updateTabUi()
                refreshVisibleList()
            }
        }
        tabPositions.setOnClickListener {
            if (selectedTab != TAB_POSITIONS) {
                selectedTab = TAB_POSITIONS
                allPositions = com.nightread.app.data.PositionHistoryManager.getHistoryForBook(context, bookSha1)
                updateTabCounts()
                updateTabUi()
                refreshVisibleList()
            }
        }

        etSearchBookmarks.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                refreshVisibleList()
            }
        })

        // Swipe to delete bookmarks
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder): Boolean = false
            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val position = vh.adapterPosition
                val bookmark = bookmarkAdapter.getBookmarkAt(position)
                if (bookmark != null) {
                    confirmAndDeleteBookmark(bookmark) {
                        bookmarkAdapter.notifyItemChanged(position)
                    }
                }
            }
        }).attachToRecyclerView(rvBookmarks)

        // Swipe to delete notes
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder): Boolean = false
            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val position = vh.adapterPosition
                val note = noteAdapter.getNoteAt(position)
                if (note != null) {
                    NoteActionDialogs.confirmAndDeleteNote(
                        context = requireContext(),
                        scope = lifecycleScope,
                        note = note,
                        onCancelled = { noteAdapter.notifyItemChanged(position) }
                    )
                }
            }
        }).attachToRecyclerView(rvNotesSheet)

        applyThemeColors(view)
        updateTabUi()

        allPositions = com.nightread.app.data.PositionHistoryManager.getHistoryForBook(context, bookSha1)
        updateTabCounts()
        refreshVisibleList()

        lifecycleScope.launch {
            val db = BookmarkDatabase.getDatabase(context)
            db.bookmarkDao().getBookmarksForBook(bookSha1).collectLatest { bookmarks ->
                allBookmarks = bookmarks
                updateTabCounts()
                refreshVisibleList()
            }
        }

        lifecycleScope.launch {
            NoteManager(context).getNotesForBook(bookSha1).collectLatest { notes ->
                allNotes = notes
                updateTabCounts()
                refreshVisibleList()
            }
        }
    }

    private fun resolveOffsetForBook(
        targetSha1: String,
        expectedOffset: Int,
        totalChars: Int,
        anchorSnippet: String?
    ): Int {
        if (anchorSnippet.isNullOrBlank()) return expectedOffset
        val raw = com.nightread.app.data.ReaderDocumentCache.getRawContent(targetSha1)
            ?.takeIf { it.isNotEmpty() }
            ?: return expectedOffset
        return com.nightread.app.data.ReadingPositionAnchorHelper.resolveOffsetWithAnchor(
            mainText = raw,
            expectedOffset = expectedOffset,
            totalChars = totalChars,
            anchorSnippet = anchorSnippet
        )
    }

    private fun navigateInReader(targetBookSha1: String, offset: Int) {
        dismiss()
        val currentActivity = activity
        if (currentActivity is BookReaderActivity) {
            currentActivity.navigateToOffset(offset)
        } else if (currentActivity is MainActivity) {
            val intent = android.content.Intent(currentActivity, BookReaderActivity::class.java).apply {
                putExtra("BOOK_SHA1", targetBookSha1)
                putExtra("NAVIGATE_TO_OFFSET", offset)
            }
            currentActivity.startActivity(intent)
        }
    }

    private fun updateTabCounts() {
        tabBookmarks.text = if (allBookmarks.isNotEmpty()) "Закладки (${allBookmarks.size})" else "Закладки"
        tabNotes.text = if (allNotes.isNotEmpty()) "Заметки (${allNotes.size})" else "Заметки"
        tabPositions.text = if (allPositions.isNotEmpty()) "Позиции (${allPositions.size})" else "Позиции"
    }

    private fun updateTabUi() {
        val accentColor = Color.parseColor("#E5C07B")
        val selectedTextColor = Color.parseColor("#12141A")
        val unselectedTextColor = Color.parseColor("#94A3B8")

        val selectedBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * resources.displayMetrics.density
            setColor(accentColor)
        }

        tabBookmarks.background = if (selectedTab == TAB_BOOKMARKS) selectedBg else null
        tabBookmarks.setTextColor(if (selectedTab == TAB_BOOKMARKS) selectedTextColor else unselectedTextColor)

        tabNotes.background = if (selectedTab == TAB_NOTES) selectedBg else null
        tabNotes.setTextColor(if (selectedTab == TAB_NOTES) selectedTextColor else unselectedTextColor)

        tabPositions.background = if (selectedTab == TAB_POSITIONS) selectedBg else null
        tabPositions.setTextColor(if (selectedTab == TAB_POSITIONS) selectedTextColor else unselectedTextColor)

        when (selectedTab) {
            TAB_BOOKMARKS -> {
                etSearchBookmarks.hint = "Поиск по закладкам"
                scrollColorFilters.visibility = View.GONE
            }
            TAB_NOTES -> {
                etSearchBookmarks.hint = "Поиск по заметкам"
                scrollColorFilters.visibility = View.VISIBLE
                setupColorFilters()
            }
            else -> {
                etSearchBookmarks.hint = "Поиск по истории позиций"
                scrollColorFilters.visibility = View.GONE
            }
        }
    }

    private fun setupColorFilters() {
        containerColorFilters.removeAllViews()
        val context = requireContext()
        val density = resources.displayMetrics.density

        val allChip = TextView(context).apply {
            text = "Все цвета"
            textSize = 12f
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(if (selectedColorFilter == null) Color.parseColor("#E5C07B") else Color.parseColor("#202A42"))
            }
            setTextColor(if (selectedColorFilter == null) Color.parseColor("#12141A") else Color.parseColor("#F1F5F9"))
            setOnClickListener {
                selectedColorFilter = null
                setupColorFilters()
                refreshVisibleList()
            }
        }
        containerColorFilters.addView(allChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = (8 * density).toInt()
        })

        com.nightread.app.data.NoteColorHelper.PALETTE.forEach { tag ->
            val isSelected = selectedColorFilter == tag.colorInt
            val tagChip = TextView(context).apply {
                text = tag.label
                textSize = 12f
                setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * density
                    setColor(if (isSelected) tag.colorInt else Color.parseColor("#202A42"))
                    setStroke((1f * density).toInt(), tag.colorInt)
                }
                setTextColor(if (isSelected) Color.parseColor("#12141A") else Color.parseColor("#F1F5F9"))
                setOnClickListener {
                    selectedColorFilter = tag.colorInt
                    setupColorFilters()
                    refreshVisibleList()
                }
            }
            containerColorFilters.addView(tagChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (8 * density).toInt()
            })
        }
    }

    private fun refreshVisibleList() {
        val query = etSearchBookmarks.text?.toString()?.trim()?.lowercase().orEmpty()
        when (selectedTab) {
            TAB_BOOKMARKS -> {
                rvNotesSheet.visibility = View.GONE
                rvPositions.visibility = View.GONE
                val filtered = allBookmarks.filter {
                    query.isEmpty() ||
                        it.snippet.lowercase().contains(query) ||
                        it.anchorSnippet.lowercase().contains(query) ||
                        "страница ${it.pageIndex + 1}".contains(query)
                }
                bookmarkAdapter.submitList(filtered)
                if (filtered.isEmpty()) {
                    rvBookmarks.visibility = View.GONE
                    layoutEmptyState.visibility = View.VISIBLE
                    tvEmptyTitle.text = "Закладок нет"
                    tvEmptyMessage.text = "Нажмите на иконку закладки во время чтения, чтобы сохранить текущую позицию."
                } else {
                    rvBookmarks.visibility = View.VISIBLE
                    layoutEmptyState.visibility = View.GONE
                }
            }
            TAB_NOTES -> {
                rvBookmarks.visibility = View.GONE
                rvPositions.visibility = View.GONE
                val filtered = allNotes.filter { note ->
                    val matchesColor = (selectedColorFilter == null || note.color == selectedColorFilter)
                    val matchesQuery = query.isEmpty() ||
                        note.selectedText.lowercase().contains(query) ||
                        note.noteText.lowercase().contains(query)
                    matchesColor && matchesQuery
                }
                noteAdapter.submitList(filtered)
                if (filtered.isEmpty()) {
                    rvNotesSheet.visibility = View.GONE
                    layoutEmptyState.visibility = View.VISIBLE
                    tvEmptyTitle.text = "Заметок нет"
                    tvEmptyMessage.text = "Выделите текст во время чтения, чтобы сохранить цитату или заметку."
                } else {
                    rvNotesSheet.visibility = View.VISIBLE
                    layoutEmptyState.visibility = View.GONE
                }
            }
            else -> {
                rvBookmarks.visibility = View.GONE
                rvNotesSheet.visibility = View.GONE
                val filtered = allPositions.filter { pt ->
                    query.isEmpty() ||
                        pt.anchorSnippet.lowercase().contains(query) ||
                        pt.deviceName.lowercase().contains(query) ||
                        "${pt.progress}%".contains(query) ||
                        "стр. ${pt.page + 1}".contains(query)
                }
                positionAdapter.submitList(filtered)
                if (filtered.isEmpty()) {
                    rvPositions.visibility = View.GONE
                    layoutEmptyState.visibility = View.VISIBLE
                    tvEmptyTitle.text = "Истории позиций пока нет"
                    tvEmptyMessage.text = "Переходы по главам, чтение и синхронизация между устройствами сохраняют до 12 точек возврата."
                } else {
                    rvPositions.visibility = View.VISIBLE
                    layoutEmptyState.visibility = View.GONE
                }
            }
        }
    }

    private fun confirmAndDeleteBookmark(bookmark: BookmarkEntity, onCancelled: () -> Unit = {}) {
        val context = requireContext()
        GlassDialogHelper.showDialog(
            context = context,
            title = "Удалить закладку?",
            message = "Вы действительно хотите удалить эту закладку?",
            iconRes = R.drawable.ic_action_delete,
            iconTint = GlassDialogHelper.DANGER,
            positiveText = "Удалить",
            positiveDestructive = true,
            onPositive = {
                lifecycleScope.launch(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    val db = BookmarkDatabase.getDatabase(context)
                    com.nightread.app.data.BookmarkSyncManager.markDeletedKey(
                        context,
                        com.nightread.app.data.BookmarkSyncManager.buildSyncKey(
                            bookmark.bookTitle,
                            bookmark.charOffset,
                            bookmark.snippet
                        )
                    )
                    if (bookmark.syncUuid.isBlank()) {
                        val ensuredUuid = com.nightread.app.data.BookmarkSyncManager.deterministicLegacyUuid(
                            bookmark.bookTitle,
                            bookmark.charOffset,
                            bookmark.snippet
                        )
                        db.bookmarkDao().updateSyncMetadata(bookmark.id, ensuredUuid, now)
                    }
                    db.bookmarkDao().softDeleteBookmarkById(bookmark.id, now)
                    com.nightread.app.data.SyncOutboxManager.markBookmarksDirty(context, now, bookmark.bookSha1)
                    com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(context)
                    withContext(Dispatchers.Main) {
                        CustomToast.show(context, "Закладка удалена")
                    }
                }
            },
            negativeText = "Отмена",
            onNegative = { onCancelled() },
            onCancel = { onCancelled() }
        )
    }

    private fun showEditBookmarkDialog(bookmark: BookmarkEntity) {
        val ctx = requireContext()
        val input = GlassDialogHelper.makeInput(
            context = ctx,
            initialText = bookmark.snippet,
            hint = "Текст закладки",
            inputTypeFlags = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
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
                lifecycleScope.launch(Dispatchers.IO) {
                    val db = BookmarkDatabase.getDatabase(ctx)
                    val now = System.currentTimeMillis()
                    val ensuredUuid = bookmark.syncUuid.takeIf { it.isNotBlank() }
                        ?: com.nightread.app.data.BookmarkSyncManager.deterministicLegacyUuid(
                            bookmark.bookTitle,
                            bookmark.charOffset,
                            bookmark.snippet
                        )
                    com.nightread.app.data.BookmarkSyncManager.unmarkDeletedKey(
                        ctx,
                        com.nightread.app.data.BookmarkSyncManager.buildSyncKey(
                            bookmark.bookTitle,
                            bookmark.charOffset,
                            updatedText
                        )
                    )
                    val updatedBookmark = bookmark.copy(
                        snippet = updatedText,
                        timestamp = now,
                        syncUuid = ensuredUuid,
                        updatedAt = now,
                        isDeleted = false
                    )
                    db.bookmarkDao().insertBookmark(updatedBookmark)
                    com.nightread.app.data.SyncOutboxManager.markBookmarksDirty(ctx, now, bookmark.bookSha1)
                    com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(ctx)
                    withContext(Dispatchers.Main) {
                        CustomToast.show(ctx, "Закладка обновлена")
                    }
                }
            },
            negativeText = "Отмена"
        )
    }

    private fun shareBookmark(bookmark: BookmarkEntity) {
        val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, "Закладка из книги")
            val shareText = "Закладка из книги \"${bookmark.bookTitle}\" (Страница ${bookmark.pageIndex + 1}):\n\n${bookmark.snippet}"
            putExtra(android.content.Intent.EXTRA_TEXT, shareText)
        }
        startActivity(android.content.Intent.createChooser(shareIntent, "Поделиться закладкой"))
    }

    private fun applyThemeColors(rootView: View) {
        val density = resources.displayMetrics.density
        val accentColor = Color.parseColor("#E5C07B")
        val textPrimaryColor = Color.parseColor("#F1F5F9")
        val textSecondaryColor = Color.parseColor("#94A3B8")
        val strokeSilver = Color.parseColor("#59B0BEC5")
        val strokeGold = Color.parseColor("#66E5C07B")
        val dividerColor = Color.parseColor("#33B0BEC5")
        val handleColor = Color.parseColor("#99E5C07B")
        val cardBgColor = Color.parseColor("#F5141B2D")
        val insetGlass = Color.parseColor("#E60E1526")
        val strokePx = (1f * density).toInt().coerceAtLeast(1)

        val cardRoot = rootView.findViewById<androidx.cardview.widget.CardView>(R.id.bookmarksCardRoot)
        cardRoot?.setCardBackgroundColor(cardBgColor)
        cardRoot?.cardElevation = 0f
        cardRoot?.foreground = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f * density
            setColor(Color.TRANSPARENT)
            setStroke(strokePx, strokeGold)
        }
        if (cardRoot != null && cardRoot.findViewWithTag<View>("liquid_wave_bg") == null) {
            val waveBg = LiquidWaveBackgroundView(requireContext()).apply {
                tag = "liquid_wave_bg"
                alpha = 0.14f
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            cardRoot.addView(waveBg, 0)
        }

        llTabSwitcher.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * density
            setColor(insetGlass)
            setStroke((1f * density).toInt().coerceAtLeast(1), strokeSilver)
        }

        tvBookmarksTitle.setTextColor(textPrimaryColor)
        tvEmptyTitle.setTextColor(textPrimaryColor)
        tvEmptyMessage.setTextColor(textSecondaryColor)

        btnClose.imageTintList = ColorStateList.valueOf(textPrimaryColor)
        ivEmptyIcon.imageTintList = ColorStateList.valueOf(accentColor)

        dragHandle.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 4f * density
            setColor(handleColor)
        }
        dividerTop.setBackgroundColor(dividerColor)

        etSearchBookmarks.setTextColor(textPrimaryColor)
        etSearchBookmarks.setHintTextColor(textSecondaryColor)
        etSearchBookmarks.backgroundTintList = null
        etSearchBookmarks.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f * density
            setColor(insetGlass)
            setStroke((1f * density).toInt().coerceAtLeast(1), strokeSilver)
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.applyStarryBackground()
        dialog?.window?.let { window ->
            val metrics = resources.displayMetrics
            val isTablet = metrics.widthPixels > metrics.heightPixels && metrics.widthPixels > 1200
            val width = if (isTablet) {
                (metrics.widthPixels * 0.50).toInt()
            } else {
                (metrics.widthPixels * 0.95).toInt()
            }

            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)

            val params = window.attributes
            params.y = 24
            window.attributes = params
            window.setWindowAnimations(R.style.NightReadBottomSheetAnimation)
        }
    }

    private class BookPositionAdapter(
        private val onClicked: (com.nightread.app.data.ProgressHistoryPoint) -> Unit
    ) : RecyclerView.Adapter<BookPositionAdapter.PositionVH>() {

        private val items = mutableListOf<com.nightread.app.data.ProgressHistoryPoint>()

        fun submitList(newItems: List<com.nightread.app.data.ProgressHistoryPoint>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PositionVH {
            val ctx = parent.context
            val density = ctx.resources.displayMetrics.density
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * density).toInt(), (11 * density).toInt(), (14 * density).toInt(), (11 * density).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * density
                    setColor(Color.parseColor("#240E1526"))
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#33B0BEC5"))
                }
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (8 * density).toInt()
                }
            }
            val tvTitle = TextView(ctx).apply {
                textSize = 14.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor("#F1F5F9"))
            }
            val tvMeta = TextView(ctx).apply {
                textSize = 12f
                setTextColor(Color.parseColor("#E5C07B"))
            }
            val tvQuote = TextView(ctx).apply {
                textSize = 12.5f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(Color.parseColor("#94A3B8"))
            }
            card.addView(tvTitle)
            card.addView(tvMeta)
            card.addView(tvQuote)
            return PositionVH(card, tvTitle, tvMeta, tvQuote)
        }

        override fun onBindViewHolder(holder: PositionVH, position: Int) {
            val pt = items[position]
            val pct = if (pt.progress > 0) pt.progress else if (pt.totalChars > 0) {
                ((pt.charOffset.toDouble() * 100.0) / pt.totalChars.toDouble()).toInt().coerceIn(0, 100)
            } else 0
            val pageStr = if (pt.page > 0) " · стр. ${pt.page + 1}" else ""
            holder.tvTitle.text = "$pct%$pageStr"

            val reasonLabel = when (pt.reason) {
                "jump" -> "до перехода"
                "before_cloud" -> "до облака"
                "cloud_skipped" -> "пропущено из облака"
                else -> "сессия чтения"
            }
            val dev = pt.deviceName.ifBlank { "Устройство" }
            val timeStr = if (pt.timestamp > 0L) {
                java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale("ru")).format(java.util.Date(pt.timestamp))
            } else ""
            holder.tvMeta.text = listOf(timeStr, dev, reasonLabel).filter { it.isNotBlank() }.joinToString(" · ")

            if (pt.anchorSnippet.isNotBlank()) {
                holder.tvQuote.visibility = View.VISIBLE
                holder.tvQuote.text = "«${pt.anchorSnippet}»"
            } else {
                holder.tvQuote.visibility = View.GONE
            }
            holder.itemView.setOnClickListener { onClicked(pt) }
        }

        class PositionVH(
            root: View,
            val tvTitle: TextView,
            val tvMeta: TextView,
            val tvQuote: TextView
        ) : RecyclerView.ViewHolder(root)
    }
}
