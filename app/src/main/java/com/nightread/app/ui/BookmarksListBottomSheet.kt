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
    private lateinit var etSearchBookmarks: android.widget.EditText

    private lateinit var bookmarkAdapter: BookBookmarkAdapter
    private lateinit var noteAdapter: BookNoteAdapter

    private var allBookmarks: List<BookmarkEntity> = emptyList()
    private var allNotes: List<NoteEntity> = emptyList()
    private var selectedTab: Int = TAB_BOOKMARKS
    private var bookSha1: String = ""
    private var activeTheme: String = "dark"

    companion object {
        private const val TAB_BOOKMARKS = 0
        private const val TAB_NOTES = 1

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
        etSearchBookmarks = view.findViewById(R.id.etSearchBookmarks)

        btnClose.setOnClickListener { dismiss() }

        rvBookmarks.layoutManager = LinearLayoutManager(context)
        bookmarkAdapter = BookBookmarkAdapter(
            themeKey = activeTheme,
            onBookmarkClicked = { bookmark -> navigateInReader(bookmark.bookSha1, bookmark.charOffset) },
            onBookmarkDeleteClicked = { bookmark -> confirmAndDeleteBookmark(bookmark) },
            onBookmarkLongClicked = { bookmark -> confirmAndDeleteBookmark(bookmark) },
            onBookmarkEditClicked = { bookmark -> showEditBookmarkDialog(bookmark) },
            onBookmarkShareClicked = { bookmark -> shareBookmark(bookmark) }
        )
        rvBookmarks.adapter = bookmarkAdapter

        rvNotesSheet.layoutManager = LinearLayoutManager(context)
        noteAdapter = BookNoteAdapter(
            themeKey = activeTheme,
            onNoteClicked = { note -> navigateInReader(note.bookId, note.charOffset) },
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
    }

    private fun updateTabUi() {
        val accentColor = Color.parseColor("#E5C07B")
        val selectedTextColor = Color.parseColor("#12141A")
        val unselectedTextColor = Color.parseColor("#9BA1AE")

        val selectedBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * resources.displayMetrics.density
            setColor(accentColor)
        }

        if (selectedTab == TAB_BOOKMARKS) {
            tabBookmarks.background = selectedBg
            tabBookmarks.setTextColor(selectedTextColor)
            tabNotes.background = null
            tabNotes.setTextColor(unselectedTextColor)
            etSearchBookmarks.hint = "Поиск по закладкам"
        } else {
            tabNotes.background = selectedBg
            tabNotes.setTextColor(selectedTextColor)
            tabBookmarks.background = null
            tabBookmarks.setTextColor(unselectedTextColor)
            etSearchBookmarks.hint = "Поиск по заметкам"
        }
    }

    private fun refreshVisibleList() {
        val query = etSearchBookmarks.text?.toString()?.trim()?.lowercase().orEmpty()
        if (selectedTab == TAB_BOOKMARKS) {
            rvNotesSheet.visibility = View.GONE
            val filtered = allBookmarks.filter {
                query.isEmpty() ||
                    it.snippet.lowercase().contains(query) ||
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
        } else {
            rvBookmarks.visibility = View.GONE
            val filtered = allNotes.filter {
                query.isEmpty() ||
                    it.selectedText.lowercase().contains(query) ||
                    it.noteText.lowercase().contains(query)
            }
            noteAdapter.submitList(filtered)
            if (filtered.isEmpty()) {
                rvNotesSheet.visibility = View.GONE
                layoutEmptyState.visibility = View.VISIBLE
                tvEmptyTitle.text = "Заметок нет"
                tvEmptyMessage.text = "Выделите слово или фразу во время чтения, чтобы сохранить перевод или заметку."
            } else {
                rvNotesSheet.visibility = View.VISIBLE
                layoutEmptyState.visibility = View.GONE
            }
        }
    }

    private fun confirmAndDeleteBookmark(bookmark: BookmarkEntity, onCancelled: () -> Unit = {}) {
        val context = requireContext()
        androidx.appcompat.app.AlertDialog.Builder(context, R.style.SettingsDialogStyle)
            .setTitle("Удалить закладку?")
            .setMessage("Вы действительно хотите удалить эту закладку?")
            .setPositiveButton("Удалить") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    val db = BookmarkDatabase.getDatabase(context)
                    db.bookmarkDao().deleteBookmark(bookmark)
                    withContext(Dispatchers.Main) {
                        CustomToast.show(context, "Закладка удалена")
                    }
                }
            }
            .setNegativeButton("Отмена") { dialog, _ ->
                dialog.dismiss()
                onCancelled()
            }
            .setOnCancelListener {
                onCancelled()
            }
            .show()
    }

    private fun showEditBookmarkDialog(bookmark: BookmarkEntity) {
        val cardBgColor = Color.parseColor("#12141A")
        val accentColor = Color.parseColor("#E5C07B")
        val textPrimaryColor = Color.parseColor("#F4F5F7")
        val textSecondaryColor = Color.parseColor("#9BA1AE")

        val builder = androidx.appcompat.app.AlertDialog.Builder(requireContext(), R.style.SettingsDialogStyle)
        builder.setTitle("Редактировать закладку")

        val input = android.widget.EditText(requireContext()).apply {
            setText(bookmark.snippet)
            setSelection(bookmark.snippet.length)
            setTextColor(textPrimaryColor)
            setHintTextColor(textSecondaryColor)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f
                setColor(
                    Color.parseColor(
                        when (activeTheme) {
                            "light", "beige" -> "#10000000"
                            "sepia", "sepia_contrast" -> "#0A000000"
                            "contrast" -> "#22ffffff"
                            else -> "#15ffffff"
                        }
                    )
                )
            }
            setPadding(32, 32, 32, 32)
        }

        val container = android.widget.FrameLayout(requireContext()).apply {
            addView(input)
            setPadding(32, 16, 32, 16)
        }
        builder.setView(container)

        builder.setPositiveButton("Сохранить") { dialog, _ ->
            val updatedText = input.text.toString()
            lifecycleScope.launch(Dispatchers.IO) {
                val db = BookmarkDatabase.getDatabase(requireContext())
                val updatedBookmark = bookmark.copy(snippet = updatedText, timestamp = System.currentTimeMillis())
                db.bookmarkDao().insertBookmark(updatedBookmark)
                withContext(Dispatchers.Main) {
                    CustomToast.show(requireContext(), "Закладка обновлена")
                }
            }
            dialog.dismiss()
        }
        builder.setNegativeButton("Отмена") { dialog, _ ->
            dialog.dismiss()
        }

        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(cardBgColor))
            dialog.applyStarryBackground()
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.setTextColor(accentColor)
            dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE)?.setTextColor(textSecondaryColor)
        }
        dialog.show()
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
        val cardBgColor = Color.parseColor("#12141A")
        val accentColor = Color.parseColor("#E5C07B")
        val textPrimaryColor = Color.parseColor("#F4F5F7")
        val textSecondaryColor = Color.parseColor("#9BA1AE")
        val dividerColor = Color.parseColor("#282D38")

        val cardRoot = rootView.findViewById<androidx.cardview.widget.CardView>(R.id.bookmarksCardRoot)
        cardRoot?.setCardBackgroundColor(cardBgColor)
        if (cardRoot != null && cardRoot.findViewWithTag<View>("liquid_wave_bg") == null) {
            val waveBg = LiquidWaveBackgroundView(requireContext()).apply {
                tag = "liquid_wave_bg"
                alpha = 0.22f
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            cardRoot.addView(waveBg, 0)
        }

        llTabSwitcher.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * resources.displayMetrics.density
            setColor(Color.parseColor("#1C2029"))
            setStroke(1, dividerColor)
        }

        tvBookmarksTitle.setTextColor(textPrimaryColor)
        tvEmptyTitle.setTextColor(textPrimaryColor)
        tvEmptyMessage.setTextColor(textSecondaryColor)

        btnClose.imageTintList = ColorStateList.valueOf(textPrimaryColor)
        ivEmptyIcon.imageTintList = ColorStateList.valueOf(accentColor)

        dragHandle.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 4f
            setColor(dividerColor)
        }
        dividerTop.setBackgroundColor(dividerColor)

        etSearchBookmarks.setTextColor(textPrimaryColor)
        etSearchBookmarks.setHintTextColor(textSecondaryColor)
        etSearchBookmarks.backgroundTintList = null
        etSearchBookmarks.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f
            setColor(Color.parseColor("#1C2029"))
            setStroke(2, dividerColor)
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
            window.setWindowAnimations(android.R.style.Animation_InputMethod)
        }
    }
}
