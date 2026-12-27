package com.nightread.app.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.Toolbar
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.tabs.TabLayout
import com.nightread.app.R
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookEntity
import com.nightread.app.data.NoteEntity
import com.nightread.app.data.NoteExportHelper
import com.nightread.app.data.NoteManager
import com.nightread.app.data.SeriesRecognitionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BookDetailActivity : BaseActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var tvAuthor: TextView
    private lateinit var tvSeries: TextView
    private lateinit var tvSeriesBanner: TextView
    private lateinit var tvAnnotation: TextView
    private lateinit var tvLanguage: TextView
    private lateinit var tvProgress: TextView
    private lateinit var tvFormatSize: TextView
    private lateinit var tvSha1: TextView
    private lateinit var tvReadMore: TextView

    private lateinit var ivCover: ImageView
    private lateinit var tvCoverLetter: TextView

    private lateinit var btnReadToolbar: TextView
    private lateinit var ivFavorite: ImageView
    private lateinit var ivWantToRead: ImageView
    private lateinit var ivShare: ImageView
    private lateinit var ivEditBook: ImageView
    private lateinit var ivDelete: ImageView

    private lateinit var tvStatusUnread: TextView
    private lateinit var tvStatusReading: TextView
    private lateinit var tvStatusFinished: TextView
    private lateinit var tvQuickFavShelf: TextView
    private lateinit var tvQuickWantShelf: TextView
    private lateinit var tvAddShelfBtn: TextView
    private lateinit var llCustomShelvesContainer: LinearLayout
    private lateinit var tvEmptyShelvesHint: TextView

    private lateinit var llFilesContainer: LinearLayout
    private lateinit var llAuthorContainer: LinearLayout
    private lateinit var llSeriesContainer: LinearLayout

    private lateinit var tabLayoutDetail: TabLayout
    private lateinit var layoutInfoContainer: LinearLayout
    private lateinit var layoutNotesContainer: LinearLayout
    private lateinit var rvNotes: RecyclerView
    private lateinit var tvNoNotes: TextView
    private var btnExportBookNotes: View? = null
    private lateinit var noteAdapter: BookNoteAdapter
    private var currentBookNotes: List<NoteEntity> = emptyList()

    private var bookSha1: String? = null
    private var currentBook: BookEntity? = null
    private var isAnnotationExpanded = false
    private var hasAnimatedCover = false

    private var onCoverPickedCallback: ((Uri?) -> Unit)? = null
    private val pickCoverLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        onCoverPickedCallback?.invoke(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_book_detail)
        com.nightread.app.data.ThemeHelper.applyTheme(this)

        findViewById<com.nightread.app.ui.StarryNightView>(R.id.starryOverlay)?.transparentBackground = true

        WindowCompat.setDecorFitsSystemWindows(window, false)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        val appBarLayout = findViewById<com.google.android.material.appbar.AppBarLayout>(R.id.appBarLayout)
        appBarLayout?.isLiftOnScroll = false
        appBarLayout?.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        appBarLayout?.setBackgroundColor(Color.TRANSPARENT)
        appBarLayout?.elevation = 0f

        toolbar.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        toolbar.setBackgroundColor(Color.TRANSPARENT)

        val nestedScrollView = findViewById<View>(R.id.nestedScrollView)

        val rootView = findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            rootView.setPadding(0, 0, 0, insets.bottom)
            appBarLayout?.setPadding(0, insets.top, 0, 0)

            val tv = TypedValue()
            var actionBarHeight = 0
            if (theme.resolveAttribute(android.R.attr.actionBarSize, tv, true)) {
                actionBarHeight = TypedValue.complexToDimensionPixelSize(tv.data, resources.displayMetrics)
            }

            nestedScrollView?.setPadding(0, insets.top + actionBarHeight, 0, 0)
            windowInsets
        }

        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowTitleEnabled(false)
        toolbar.setNavigationOnClickListener { supportFinishAfterTransition() }

        tvTitle = findViewById(R.id.tvTitle)
        tvAuthor = findViewById(R.id.tvAuthor)
        tvSeries = findViewById(R.id.tvSeries)
        tvSeriesBanner = findViewById(R.id.tvSeriesBanner)
        tvAnnotation = findViewById(R.id.tvAnnotation)
        tvReadMore = findViewById(R.id.tvReadMore)

        tvLanguage = findViewById(R.id.tvLanguage)
        tvProgress = findViewById(R.id.tvProgress)
        tvFormatSize = findViewById(R.id.tvFormatSize)
        tvSha1 = findViewById(R.id.tvSha1)

        ivCover = findViewById(R.id.ivCover)
        tvCoverLetter = findViewById(R.id.tvCoverLetter)

        btnReadToolbar = findViewById(R.id.btnReadToolbar)
        ivFavorite = findViewById(R.id.ivFavorite)
        ivWantToRead = findViewById(R.id.ivWantToRead)
        ivShare = findViewById(R.id.ivShare)
        ivEditBook = findViewById(R.id.ivEditBook)
        ivDelete = findViewById(R.id.ivDelete)

        tvStatusUnread = findViewById(R.id.tvStatusUnread)
        tvStatusReading = findViewById(R.id.tvStatusReading)
        tvStatusFinished = findViewById(R.id.tvStatusFinished)
        tvQuickFavShelf = findViewById(R.id.tvQuickFavShelf)
        tvQuickWantShelf = findViewById(R.id.tvQuickWantShelf)
        tvAddShelfBtn = findViewById(R.id.tvAddShelfBtn)
        llCustomShelvesContainer = findViewById(R.id.llCustomShelvesContainer)
        tvEmptyShelvesHint = findViewById(R.id.tvEmptyShelvesHint)

        llFilesContainer = findViewById(R.id.llFilesContainer)
        llAuthorContainer = findViewById(R.id.llAuthorContainer)
        llSeriesContainer = findViewById(R.id.llSeriesContainer)

        tabLayoutDetail = findViewById(R.id.tabLayoutDetail)
        layoutInfoContainer = findViewById(R.id.layoutInfoContainer)
        layoutNotesContainer = findViewById(R.id.layoutNotesContainer)
        rvNotes = findViewById(R.id.rvNotes)
        tvNoNotes = findViewById(R.id.tvNoNotes)

        btnReadToolbar.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E5C07B"))
        btnReadToolbar.setTextColor(Color.parseColor("#12141A"))

        bookSha1 = intent.getStringExtra("BOOK_SHA1")
        Log.d("BookDetailActivity", "onCreate: Opened BookDetailActivity with BOOK_SHA1 = $bookSha1")

        if (bookSha1.isNullOrEmpty()) {
            Log.e("BookDetailActivity", "onCreate: BOOK_SHA1 is null or empty! Finishing activity.")
            finish()
            return
        }

        ViewCompat.setTransitionName(ivCover, "cover_$bookSha1")
        supportPostponeEnterTransition()

        tvReadMore.setOnClickListener {
            toggleAnnotation()
        }

        setupNotesTab(bookSha1!!)
        setupClickListeners()
    }

    private fun setupNotesTab(sha1: String) {
        tabLayoutDetail.visibility = View.VISIBLE
        rvNotes.layoutManager = LinearLayoutManager(this)
        noteAdapter = BookNoteAdapter(
            themeKey = "dark",
            onNoteClicked = { note ->
                val intent = Intent(this, BookReaderActivity::class.java).apply {
                    putExtra("BOOK_SHA1", sha1)
                    putExtra("NAVIGATE_TO_OFFSET", note.charOffset)
                }
                startActivity(intent)
                overridePendingTransition(R.anim.fade_in_custom, R.anim.fade_out_custom)
            },
            onNoteEditClicked = { note ->
                NoteActionDialogs.showEditNoteDialog(this, lifecycleScope, note)
            },
            onNoteDeleteClicked = { note ->
                NoteActionDialogs.confirmAndDeleteNote(this, lifecycleScope, note)
            },
            onNoteShareClicked = { note ->
                NoteActionDialogs.shareNote(this, note)
            }
        )
        rvNotes.adapter = noteAdapter

        tabLayoutDetail.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                val showNotes = tab?.position == 1
                layoutInfoContainer.visibility = if (showNotes) View.GONE else View.VISIBLE
                layoutNotesContainer.visibility = if (showNotes) View.VISIBLE else View.GONE
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        btnExportBookNotes = findViewById(R.id.btnExportBookNotes)
        btnExportBookNotes?.setOnClickListener {
            val title = currentBook?.title?.takeIf { it.isNotBlank() } ?: "Книга"
            NoteExportHelper.showExportDialog(
                context = this,
                scope = lifecycleScope,
                title = title,
                fileNameBase = title,
                notes = currentBookNotes,
                includeBookTitlePerNote = false
            )
        }

        lifecycleScope.launch {
            NoteManager(this@BookDetailActivity).getNotesForBook(sha1).collectLatest { notes ->
                currentBookNotes = notes
                noteAdapter.submitList(notes)
                val notesTab = tabLayoutDetail.getTabAt(1)
                notesTab?.text = if (notes.isNotEmpty()) {
                    "${getString(R.string.tab_notes)} (${notes.size})"
                } else {
                    getString(R.string.tab_notes)
                }
                if (notes.isEmpty()) {
                    rvNotes.visibility = View.GONE
                    btnExportBookNotes?.visibility = View.GONE
                    tvNoNotes.visibility = View.VISIBLE
                } else {
                    rvNotes.visibility = View.VISIBLE
                    btnExportBookNotes?.visibility = View.VISIBLE
                    tvNoNotes.visibility = View.GONE
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        loadBookData()
    }

    private fun setupClickListeners() {
        btnReadToolbar.setOnClickListener {
            val intent = Intent(this, BookReaderActivity::class.java).apply {
                putExtra("BOOK_SHA1", bookSha1)
            }
            startActivity(intent)
            overridePendingTransition(R.anim.fade_in_custom, R.anim.fade_out_custom)
        }

        ivFavorite.setOnClickListener {
            toggleFavorite()
        }

        ivWantToRead.setOnClickListener {
            toggleWantToRead()
        }

        ivShare.setOnClickListener {
            shareBookFile()
        }

        ivEditBook.setOnClickListener {
            showEditBookDialog()
        }

        ivDelete.setOnClickListener {
            showDeleteConfirmation()
        }

        tvStatusUnread.setOnClickListener {
            applyQuickReadingStatus(com.nightread.app.data.BookReadingStatus.ReadingCategory.UNREAD)
        }
        tvStatusReading.setOnClickListener {
            applyQuickReadingStatus(com.nightread.app.data.BookReadingStatus.ReadingCategory.READING)
        }
        tvStatusFinished.setOnClickListener {
            applyQuickReadingStatus(com.nightread.app.data.BookReadingStatus.ReadingCategory.FINISHED)
        }
        tvQuickFavShelf.setOnClickListener { toggleFavorite() }
        tvQuickWantShelf.setOnClickListener { toggleWantToRead() }
        tvAddShelfBtn.setOnClickListener { showAddShelfDialog() }
    }

    private fun toggleFavorite() {
        val book = currentBook ?: return
        val updated = book.copy(isFavorite = !book.isFavorite)
        animateFavoriteIcon()
        lifecycleScope.launch {
            val db = AppDatabase.getDatabase(this@BookDetailActivity)
            withContext(Dispatchers.IO) {
                db.bookDao().updateBook(updated)
                com.nightread.app.data.LibraryFlagsSyncStore.recordFlagChange(this@BookDetailActivity, updated.sha1)
            }
            currentBook = updated
            updateFavoriteIcon(updated.isFavorite)
            renderShelvesAndStatus(updated)
        }
    }

    private fun animateFavoriteIcon() {
        val scaleXUp = android.animation.ObjectAnimator.ofFloat(ivFavorite, View.SCALE_X, 1.0f, 1.3f).setDuration(150)
        val scaleYUp = android.animation.ObjectAnimator.ofFloat(ivFavorite, View.SCALE_Y, 1.0f, 1.3f).setDuration(150)
        val scaleXDown = android.animation.ObjectAnimator.ofFloat(ivFavorite, View.SCALE_X, 1.3f, 1.0f).setDuration(150)
        val scaleYDown = android.animation.ObjectAnimator.ofFloat(ivFavorite, View.SCALE_Y, 1.3f, 1.0f).setDuration(150)

        val zoomUp = android.animation.AnimatorSet().apply {
            playTogether(scaleXUp, scaleYUp)
        }
        val zoomDown = android.animation.AnimatorSet().apply {
            playTogether(scaleXDown, scaleYDown)
        }

        val pulseSet = android.animation.AnimatorSet().apply {
            playSequentially(zoomUp, zoomDown)
        }
        pulseSet.start()
    }

    private fun animateCoverIntro() {
        if (hasAnimatedCover) return
        hasAnimatedCover = true

        ivCover.scaleX = 0.85f
        ivCover.scaleY = 0.85f
        ivCover.alpha = 0f

        ivCover.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .alpha(1.0f)
            .setDuration(350)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
    }

    private fun toggleWantToRead() {
        val book = currentBook ?: return
        val updated = book.copy(isWantToRead = !book.isWantToRead)
        lifecycleScope.launch {
            val db = AppDatabase.getDatabase(this@BookDetailActivity)
            withContext(Dispatchers.IO) {
                db.bookDao().updateBook(updated)
                com.nightread.app.data.LibraryFlagsSyncStore.recordFlagChange(this@BookDetailActivity, updated.sha1)
            }
            currentBook = updated
            updateWantToReadIcon(updated.isWantToRead)
            renderShelvesAndStatus(updated)
        }
    }

    private fun updateFavoriteIcon(isFav: Boolean) {
        if (isFav) {
            ivFavorite.setImageResource(android.R.drawable.btn_star_big_on)
            ivFavorite.setColorFilter(Color.parseColor("#FF5C5C"))
        } else {
            ivFavorite.setImageResource(android.R.drawable.btn_star_big_off)
            ivFavorite.setColorFilter(Color.parseColor("#94A3B8"))
        }
    }

    private fun updateWantToReadIcon(isWantToRead: Boolean) {
        if (isWantToRead) {
            ivWantToRead.setImageResource(R.drawable.ic_pin_filled)
            ivWantToRead.setColorFilter(Color.parseColor("#FF5C5C"))
        } else {
            ivWantToRead.setImageResource(R.drawable.ic_pin)
            ivWantToRead.setColorFilter(Color.parseColor("#94A3B8"))
        }
    }

    private fun shareBookFile() {
        val book = currentBook ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val db = AppDatabase.getDatabase(this@BookDetailActivity)
            val file = com.nightread.app.data.BookFileResolver.resolveBookFile(this@BookDetailActivity, book, db)
            if (file == null || !file.exists()) {
                withContext(Dispatchers.Main) {
                    CustomToast.show(this@BookDetailActivity, "Файл книги не найден на устройстве")
                }
                return@launch
            }

            withContext(Dispatchers.Main) {
                try {
                    val mimeType = when {
                        file.name.endsWith(".fb2", ignoreCase = true) ||
                            file.name.endsWith(".fb2.zip", ignoreCase = true) ||
                            file.name.endsWith(".fb3", ignoreCase = true) ||
                            file.name.endsWith(".fb3.zip", ignoreCase = true) -> "application/x-fictionbook+xml"
                        file.name.endsWith(".epub", ignoreCase = true) -> "application/epub+zip"
                        file.name.endsWith(".mobi", ignoreCase = true) ||
                            file.name.endsWith(".azw", ignoreCase = true) ||
                            file.name.endsWith(".azw3", ignoreCase = true) -> "application/x-mobipocket-ebook"
                        file.name.endsWith(".html", ignoreCase = true) ||
                            file.name.endsWith(".htm", ignoreCase = true) -> "text/html"
                        else -> "*/*"
                    }
                    val uri: Uri = FileProvider.getUriForFile(
                        this@BookDetailActivity,
                        "$packageName.fileprovider",
                        file
                    )
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, book.title)
                        putExtra(
                            Intent.EXTRA_TEXT,
                            "Книга: ${book.title}" + if (!book.author.isNullOrEmpty()) " (${book.author})" else ""
                        )
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "Поделиться книгой"))
                } catch (e: Exception) {
                    Log.e("BookDetailActivity", "Sharing failed", e)
                    CustomToast.show(this@BookDetailActivity, "Не удалось поделиться файлом")
                }
            }
        }
    }

    private fun showDeleteConfirmation() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val hasPerm = com.nightread.app.util.StoragePermissionHelper.hasStoragePermission(this)
        val cbDeleteFile = android.widget.CheckBox(this).apply {
            text = "Также удалить файл с устройства"
            isChecked = false
        }.also { GlassDialogHelper.styleCheckBox(it) }
        container.addView(cbDeleteFile)

        if (!hasPerm) {
            val hintView = TextView(this).apply {
                text = "Примечание: без разрешения на доступ к файлам на внешнем хранилище файл с устройства может не удалиться."
                textSize = 12f
                setTextColor(GlassDialogHelper.WARNING)
                setPadding(0, dpToPx(6), 0, 0)
            }
            container.addView(hintView)
        }

        GlassDialogHelper.showDialog(
            context = this,
            title = "Удалить книгу?",
            message = "Удалить книгу «${currentBook?.title ?: "Без названия"}» из библиотеки?",
            iconRes = R.drawable.ic_action_delete,
            iconTint = GlassDialogHelper.DANGER,
            contentView = container,
            wrapContentInCard = true,
            positiveText = "Удалить",
            positiveDestructive = true,
            onPositive = {
                deleteBook(deleteFromDevice = cbDeleteFile.isChecked)
            },
            negativeText = "Отмена"
        )
    }

    private fun deleteBook(deleteFromDevice: Boolean) {
        val sha1 = bookSha1 ?: return
        val book = currentBook ?: return
        lifecycleScope.launch {
            val result = com.nightread.app.data.BookDeletionManager.deleteBooks(
                context = this@BookDetailActivity,
                books = listOf(book),
                deleteFromDevice = deleteFromDevice,
                recordAsDeleted = true
            )
            val msg = when {
                !deleteFromDevice -> "Книга удалена из библиотеки"
                result.failedFiles > 0 -> "Удалено из библиотеки, но файл с устройства удалить не удалось"
                result.deletedFiles > 0 -> "Книга удалена из библиотеки и с устройства"
                else -> "Книга удалена из библиотеки (файл на устройстве не найден)"
            }
            CustomToast.show(this@BookDetailActivity, msg)
            finish()
        }
    }

    private fun loadBookData() {
        val sha1 = bookSha1 ?: return
        lifecycleScope.launch {
            val db = AppDatabase.getDatabase(this@BookDetailActivity)

            val book = withContext(Dispatchers.IO) {
                db.bookDao().getBookBySha1(sha1)
            }
            val copies = withContext(Dispatchers.IO) {
                db.bookDao().getBooksBySha1(sha1)
            }

            if (book != null) {
                currentBook = book
                tvTitle.text = book.title

                val authorName = book.author?.takeIf { it.isNotBlank() } ?: "Неизвестен"
                tvAuthor.text = authorName
                llAuthorContainer.setOnClickListener {
                    val intent = Intent(this@BookDetailActivity, AuthorBooksActivity::class.java).apply {
                        putExtra("AUTHOR_NAME", authorName)
                    }
                    startActivity(intent)
                    overridePendingTransition(R.anim.fade_in_custom, R.anim.fade_out_custom)
                }

                // Скрываем дублирующий баннер, оставляя только один блок серии
                tvSeriesBanner.visibility = View.GONE
                if (!book.series.isNullOrEmpty()) {
                    llSeriesContainer.visibility = View.VISIBLE
                    val indexText = if (book.seriesIndex != null && book.seriesIndex > 0) " №${book.seriesIndex}" else ""
                    tvSeries.text = "${book.series}$indexText"
                    llSeriesContainer.setOnClickListener {
                        val intent = Intent(this@BookDetailActivity, SeriesBooksActivity::class.java).apply {
                            putExtra("SERIES_NAME", book.series)
                        }
                        startActivity(intent)
                        overridePendingTransition(R.anim.fade_in_custom, R.anim.fade_out_custom)
                    }
                } else {
                    llSeriesContainer.visibility = View.GONE
                }

                setupAnnotation(book, db)
                tvAnnotation.setOnClickListener { toggleAnnotation() }

                val langCode = book.language ?: "ru"
                val displayLanguage = when (langCode.lowercase(Locale.ROOT)) {
                    "ru", "rus", "russian" -> "Русский"
                    "en", "eng", "english" -> "Английский"
                    "de", "deu", "ger", "german" -> "Немецкий"
                    else -> langCode
                }
                tvLanguage.text = displayLanguage

                tvProgress.text = formatProgressSummary(book)

                val filePath = book.filePath
                var formatName = "FB2"
                var sizeBytes = book.fileSize
                if (!filePath.isNullOrEmpty()) {
                    val file = File(filePath)
                    formatName = file.extension.uppercase(Locale.ROOT).ifEmpty { "FB2" }
                    if (sizeBytes == 0L && file.exists()) {
                        sizeBytes = file.length()
                    }
                }
                val sizeKb = sizeBytes / 1024
                val sizeText = if (sizeKb > 1024) {
                    String.format(Locale.US, "%.1f МБ", sizeKb / 1024.0)
                } else {
                    "$sizeKb КБ"
                }
                tvFormatSize.text = "$formatName, $sizeText"
                tvSha1.text = "SHA-1: ${book.sha1}"

                updateFavoriteIcon(book.isFavorite)
                updateWantToReadIcon(book.isWantToRead)
                renderShelvesAndStatus(book)

                val existingCoverFile = if (!book.coverPath.isNullOrEmpty()) File(book.coverPath) else null
                if (existingCoverFile != null && existingCoverFile.exists()) {
                    ivCover.load(existingCoverFile) {
                        listener(
                            onSuccess = { _, result ->
                                val bitmapDrawable = result.drawable as? android.graphics.drawable.BitmapDrawable
                                val bitmap = bitmapDrawable?.bitmap
                                if (bitmap != null) {
                                    androidx.palette.graphics.Palette.from(bitmap).generate { palette ->
                                        if (palette != null) {
                                            applyPaletteColors(palette)
                                        }
                                    }
                                }
                                supportStartPostponedEnterTransition()
                            },
                            onError = { _, _ ->
                                supportStartPostponedEnterTransition()
                            }
                        )
                    }
                    tvCoverLetter.visibility = View.GONE
                } else if (!book.filePath.isNullOrEmpty() &&
                    com.nightread.app.data.BookFormatHelper.isWebViewBook(book.filePath) &&
                    !com.nightread.app.data.BookMetadataSyncStore.isCoverExplicitlyCleared(this@BookDetailActivity, book.sha1)
                ) {
                    ivCover.setImageDrawable(null)
                    tvCoverLetter.visibility = View.VISIBLE
                    tvCoverLetter.text = if (book.title.isNotEmpty()) book.title.take(1).uppercase(Locale.ROOT) else "?"
                    lifecycleScope.launch(Dispatchers.IO) {
                        val bookFile = com.nightread.app.data.BookFileResolver.resolveBookFile(this@BookDetailActivity, book, db)
                        if (bookFile != null && bookFile.exists()) {
                            val resolvedPath = bookFile.absolutePath
                            val extractedCover = if (resolvedPath.endsWith(".epub", ignoreCase = true)) {
                                val metadata = com.nightread.app.data.EpubIdentifierHelper.getEpubMetadata(bookFile)
                                com.nightread.app.data.EpubIdentifierHelper.extractAndSaveEpubCover(bookFile, metadata?.coverPath, book.sha1, this@BookDetailActivity)
                            } else if (
                                resolvedPath.endsWith(".html", ignoreCase = true) ||
                                resolvedPath.endsWith(".htm", ignoreCase = true) ||
                                resolvedPath.endsWith(".md", ignoreCase = true) ||
                                resolvedPath.endsWith(".docx", ignoreCase = true) ||
                                resolvedPath.endsWith(".doc", ignoreCase = true)
                            ) {
                                null
                            } else {
                                val parsed = com.nightread.app.service.MobiParser.parse(bookFile, book.title)
                                if (parsed.coverBytes != null && parsed.coverBytes.isNotEmpty()) {
                                    try {
                                        val coversDir = File(filesDir, "covers")
                                        if (!coversDir.exists()) coversDir.mkdirs()
                                        val coverFile = File(coversDir, "${book.sha1}.jpg")
                                        coverFile.writeBytes(parsed.coverBytes)
                                        coverFile.absolutePath
                                    } catch (_: Exception) {
                                        null
                                    }
                                } else {
                                    null
                                }
                            }
                            if (!extractedCover.isNullOrEmpty() && File(extractedCover).exists()) {
                                db.bookDao().updateBook(book.copy(coverPath = extractedCover))
                                withContext(Dispatchers.Main) {
                                    tvCoverLetter.visibility = View.GONE
                                    ivCover.load(File(extractedCover))
                                }
                            }
                        }
                    }
                    supportStartPostponedEnterTransition()
                } else {
                    ivCover.setImageDrawable(null)
                    tvCoverLetter.visibility = View.VISIBLE
                    tvCoverLetter.text = if (book.title.isNotEmpty()) book.title.take(1).uppercase(Locale.ROOT) else "?"
                    supportStartPostponedEnterTransition()
                }

                renderFilesList(copies)

                ivCover.post {
                    animateCoverIntro()
                }
            } else {
                supportStartPostponedEnterTransition()
                finish()
            }
        }
    }

    private fun setupAnnotation(book: BookEntity, db: AppDatabase) {
        val dbAnnotation = book.annotation

        if (!dbAnnotation.isNullOrEmpty() && dbAnnotation != "Аннотация отсутствует") {
            tvAnnotation.text = dbAnnotation
            checkAnnotationLength()
        } else if (!book.filePath.isNullOrEmpty()) {
            tvAnnotation.text = "Загрузка аннотации..."
            lifecycleScope.launch(Dispatchers.IO) {
                val resolvedFile = com.nightread.app.data.BookFileResolver.resolveBookFile(this@BookDetailActivity, book, db)
                val fileAnnotation = if (resolvedFile != null && resolvedFile.exists()) {
                    readAnnotationFromFile(resolvedFile.absolutePath)
                } else {
                    null
                }
                withContext(Dispatchers.Main) {
                    if (!fileAnnotation.isNullOrEmpty()) {
                        tvAnnotation.text = fileAnnotation
                        checkAnnotationLength()
                        currentBook = currentBook?.copy(annotation = fileAnnotation)
                        launch(Dispatchers.IO) {
                            db.bookDao().updateBook(book.copy(annotation = fileAnnotation))
                        }
                    } else {
                        tvAnnotation.text = "Аннотация отсутствует"
                        tvReadMore.visibility = View.GONE
                    }
                }
            }
        } else {
            tvAnnotation.text = "Аннотация отсутствует"
            tvReadMore.visibility = View.GONE
        }
    }

    private fun checkAnnotationLength() {
        tvAnnotation.post {
            if (tvAnnotation.layout != null && tvAnnotation.layout.lineCount > 5) {
                tvReadMore.visibility = View.VISIBLE
                tvAnnotation.maxLines = 5
                isAnnotationExpanded = false
            } else {
                tvReadMore.visibility = View.GONE
            }
        }
    }

    private fun toggleAnnotation() {
        val parentLayout = findViewById<android.view.ViewGroup>(R.id.llAnnotationContainer) ?: tvAnnotation.parent as? android.view.ViewGroup
        if (parentLayout != null) {
            android.transition.TransitionManager.beginDelayedTransition(parentLayout)
        }
        if (isAnnotationExpanded) {
            tvAnnotation.maxLines = 5
            tvReadMore.text = "...читать далее"
        } else {
            tvAnnotation.maxLines = Integer.MAX_VALUE
            tvReadMore.text = "Свернуть"
        }
        isAnnotationExpanded = !isAnnotationExpanded
    }

    private fun renderFilesList(copies: List<BookEntity>) {
        llFilesContainer.removeAllViews()
        val textPrimaryColor = Color.parseColor("#F1F5F9")
        val textSecondaryColor = Color.parseColor("#94A3B8")

        val outValue = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)

        copies.forEachIndexed { index, copy ->
            val copyLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dpToPx(8), 0, dpToPx(8))
                setBackgroundResource(outValue.resourceId)
                isClickable = true
                isFocusable = true
            }

            val tvFileIndex = TextView(this).apply {
                text = "Файл №${index + 1}"
                textSize = 14f
                setTextColor(textPrimaryColor)
                setTypeface(null, android.graphics.Typeface.BOLD)
            }

            val tvFilePath = TextView(this).apply {
                text = copy.filePath ?: "Встроенный файл"
                textSize = 12f
                setTextColor(textSecondaryColor)
                setPadding(0, dpToPx(2), 0, 0)
            }

            copyLayout.addView(tvFileIndex)
            copyLayout.addView(tvFilePath)
            llFilesContainer.addView(copyLayout)
        }
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private suspend fun readAnnotationFromFile(filePath: String): String? = withContext(Dispatchers.IO) {
        val pathLower = filePath.lowercase(Locale.ROOT)
        if (pathLower.endsWith(".epub")) {
            val file = File(filePath)
            if (file.exists()) {
                val metadata = com.nightread.app.data.EpubIdentifierHelper.getEpubMetadata(file)
                if (!metadata?.description.isNullOrBlank()) {
                    return@withContext metadata!!.description
                }
            }
        }
        val bytes = readFirstBytesOfFb2(filePath)
        if (bytes == null || bytes.isEmpty()) return@withContext null

        val detectedEncoding = parseEncodingFromProlog(bytes)
        val charsetsToTry = mutableListOf<String>()

        if (detectedEncoding != null) {
            charsetsToTry.add(detectedEncoding)
        }

        val fallbacks = listOf("UTF-8", "windows-1251", "KOI8-R", "ISO-8859-1")
        for (fallback in fallbacks) {
            if (!charsetsToTry.contains(fallback)) {
                charsetsToTry.add(fallback)
            }
        }

        for (charset in charsetsToTry) {
            try {
                if (!java.nio.charset.Charset.isSupported(charset)) continue
                val bais = java.io.ByteArrayInputStream(bytes)
                val annotation = extractAnnotationFromStream(bais, charset)
                if (annotation != null && annotation.isNotEmpty()) {
                    return@withContext annotation
                }
            } catch (e: Exception) {
                Log.e("BookDetail", "Error parsing annotation with charset $charset", e)
            }
        }
        null
    }

    private fun readFirstBytesOfFb2(filePath: String, limit: Int = 256 * 1024): ByteArray? {
        val file = File(filePath)
        if (!file.exists()) return null

        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext == "zip") {
            try {
                java.io.FileInputStream(file).use { fis ->
                    java.util.zip.ZipInputStream(fis).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val entryName = entry.name.lowercase(Locale.ROOT)
                            if (!entry.isDirectory && (entryName.endsWith(".fb2") || entryName.endsWith(".fb2.xml"))) {
                                val bos = java.io.ByteArrayOutputStream()
                                val buffer = ByteArray(4096)
                                var totalRead = 0
                                var read = 0
                                while (totalRead < limit && zis.read(buffer).also { read = it } != -1) {
                                    val toWrite = minOf(read, limit - totalRead)
                                    bos.write(buffer, 0, toWrite)
                                    totalRead += toWrite
                                }
                                return bos.toByteArray()
                            }
                            entry = zis.nextEntry
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("BookDetail", "Error reading ZIP file: $filePath", e)
            }
        } else {
            try {
                java.io.FileInputStream(file).use { fis ->
                    val bos = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    var totalRead = 0
                    var read = 0
                    while (totalRead < limit && fis.read(buffer).also { read = it } != -1) {
                        val toWrite = minOf(read, limit - totalRead)
                        bos.write(buffer, 0, toWrite)
                        totalRead += toWrite
                    }
                    return bos.toByteArray()
                }
            } catch (e: Exception) {
                Log.e("BookDetail", "Error reading FB2 file: $filePath", e)
            }
        }
        return null
    }

    private fun parseEncodingFromProlog(bytes: ByteArray): String? {
        try {
            val size = minOf(bytes.size, 1024)
            val header = String(bytes, 0, size, java.nio.charset.StandardCharsets.ISO_8859_1)
            val match = """<\?xml[^>]*encoding=["']([^"']+)["']""".toRegex(RegexOption.IGNORE_CASE).find(header)
            if (match != null) {
                return match.groupValues[1].trim()
            }
        } catch (e: Exception) {
            Log.e("BookDetail", "Error parsing XML prolog encoding", e)
        }
        return null
    }

    private fun extractAnnotationFromStream(inputStream: java.io.InputStream, charsetName: String): String? {
        try {
            val factory = org.xmlpull.v1.XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = false
            val parser = factory.newPullParser()
            val reader = java.io.InputStreamReader(inputStream, charsetName)
            parser.setInput(reader)

            var eventType = parser.eventType
            var inAnnotation = false
            val annotationText = java.lang.StringBuilder()

            while (eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                val tagName = parser.name?.lowercase(Locale.ROOT)
                when (eventType) {
                    org.xmlpull.v1.XmlPullParser.START_TAG -> {
                        if (tagName == "annotation" || tagName == "description") {
                            inAnnotation = true
                        }
                    }
                    org.xmlpull.v1.XmlPullParser.TEXT -> {
                        if (inAnnotation) {
                            val txt = parser.text
                            if (txt != null) {
                                annotationText.append(txt)
                            }
                        }
                    }
                    org.xmlpull.v1.XmlPullParser.END_TAG -> {
                        if (tagName == "p" && inAnnotation) {
                            annotationText.append("\n")
                        } else if (tagName == "annotation" || tagName == "description") {
                            inAnnotation = false
                            break
                        }
                    }
                }
                eventType = parser.next()
            }

            val result = annotationText.toString().trim()
            return if (result.isNotEmpty()) result else null
        } catch (e: Exception) {
            Log.e("BookDetail", "Failed to parse XML using charset $charsetName", e)
        }
        return null
    }

    private fun applyPaletteColors(palette: androidx.palette.graphics.Palette) {
        val defaultAccent = androidx.core.content.ContextCompat.getColor(this, R.color.accent)
        val vibrantColor = palette.getVibrantColor(palette.getLightVibrantColor(palette.getDominantColor(defaultAccent)))
        val darkMutedColor = palette.getDarkMutedColor(palette.getDarkVibrantColor(0xFF140C26.toInt()))

        val coordinatorLayout = findViewById<androidx.coordinatorlayout.widget.CoordinatorLayout>(R.id.coordinatorLayout)
        if (coordinatorLayout != null) {
            val bgGradient = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    adjustAlpha(vibrantColor, 0.28f),
                    adjustAlpha(darkMutedColor, 0.12f),
                    0x00000000
                )
            )
            coordinatorLayout.background = bgGradient
        }

        val flCoverContainer = findViewById<View>(R.id.flCoverContainer)
        if (flCoverContainer != null) {
            val coverGlow = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                val radiusPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24f, resources.displayMetrics)
                cornerRadius = radiusPx
                setStroke(0, 0)
                colors = intArrayOf(
                    adjustAlpha(vibrantColor, 0.40f),
                    0x00000000
                )
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 180f, resources.displayMetrics)
            }
            flCoverContainer.background = coverGlow
        }

        tvAuthor.setTextColor(vibrantColor)
        tvSeries.setTextColor(vibrantColor)
        tvReadMore.setTextColor(vibrantColor)

        btnReadToolbar.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E5C07B"))
        btnReadToolbar.setTextColor(Color.parseColor("#12141A"))
    }

    private fun formatProgressSummary(book: BookEntity): String {
        val percent = com.nightread.app.data.BookReadingStatus.displayProgressPercent(book)
        val isFinished = com.nightread.app.data.BookReadingStatus.isFinished(book)
        val isStarted = com.nightread.app.data.BookReadingStatus.hasStartedReading(book)
        val formattedDate = if (book.lastReadTime > 0L) {
            val sdf = SimpleDateFormat("d MMMM yyyy г. HH:mm", Locale("ru"))
            sdf.format(Date(book.lastReadTime))
        } else {
            null
        }
        return when {
            isFinished -> if (formattedDate != null) "Прочитано (100%), $formattedDate" else "Прочитано (100%)"
            isStarted && book.currentPageIndex > 0 -> if (formattedDate != null) {
                "Стр. ${book.currentPageIndex + 1} ($percent%), $formattedDate"
            } else {
                "Стр. ${book.currentPageIndex + 1} ($percent%)"
            }
            isStarted -> if (formattedDate != null) "$percent%, $formattedDate" else "$percent%"
            else -> "Не начата (0%)"
        }
    }

    private fun stylePill(view: TextView, selected: Boolean, accentHex: String = "#E5C07B") {
        val accent = Color.parseColor(accentHex)
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(12).toFloat()
            if (selected) {
                setColor(Color.argb(44, Color.red(accent), Color.green(accent), Color.blue(accent)))
                setStroke(dpToPx(1), accent)
            } else {
                setColor(Color.parseColor("#18FFFFFF"))
                setStroke(dpToPx(1), Color.parseColor("#2AFFFFFF"))
            }
        }
        view.background = bg
        view.setTextColor(if (selected) accent else Color.parseColor("#C7CCD8"))
    }

    private fun renderShelvesAndStatus(book: BookEntity) {
        val cat = com.nightread.app.data.BookReadingStatus.getCategory(book)
        stylePill(tvStatusUnread, cat == com.nightread.app.data.BookReadingStatus.ReadingCategory.UNREAD)
        stylePill(tvStatusReading, cat == com.nightread.app.data.BookReadingStatus.ReadingCategory.READING)
        stylePill(tvStatusFinished, cat == com.nightread.app.data.BookReadingStatus.ReadingCategory.FINISHED)

        tvQuickFavShelf.text = if (book.isFavorite) "★ ${getString(R.string.shelf_favorite)}" else "☆ ${getString(R.string.shelf_favorite)}"
        stylePill(tvQuickFavShelf, book.isFavorite, "#E5C07B")

        tvQuickWantShelf.text = getString(R.string.shelf_want_to_read)
        stylePill(tvQuickWantShelf, book.isWantToRead, "#E5C07B")

        tvAddShelfBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(12).toFloat()
            setColor(Color.argb(32, 229, 192, 123))
            setStroke(dpToPx(1), Color.parseColor("#66E5C07B"))
        }

        val shelves = com.nightread.app.data.BookShelvesHelper.parseShelves(book.tags)
        llCustomShelvesContainer.removeAllViews()
        if (shelves.isEmpty()) {
            tvEmptyShelvesHint.visibility = View.VISIBLE
        } else {
            tvEmptyShelvesHint.visibility = View.GONE
            renderWrappingShelfRows(llCustomShelvesContainer, shelves) { clickedShelf ->
                removeShelfFromBook(clickedShelf)
            }
        }
    }

    private fun renderWrappingShelfRows(
        container: LinearLayout,
        shelves: List<String>,
        onRemoveClick: (String) -> Unit
    ) {
        val availWidthPx = (resources.displayMetrics.widthPixels - dpToPx(96)).coerceAtLeast(dpToPx(180))
        var currentRow: LinearLayout? = null
        var currentRowWidth = 0

        fun newRow(): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dpToPx(6)
                }
            }.also { container.addView(it) }
        }

        for (shelf in shelves) {
            val chip = TextView(this).apply {
                text = "$shelf  ×"
                textSize = 12.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor("#E5C07B"))
                setPadding(dpToPx(12), dpToPx(6), dpToPx(12), dpToPx(6))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpToPx(14).toFloat()
                    setColor(Color.argb(30, 229, 192, 123))
                    setStroke(dpToPx(1), Color.parseColor("#55E5C07B"))
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { onRemoveClick(shelf) }
            }
            chip.measure(
                View.MeasureSpec.makeMeasureSpec(availWidthPx, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val chipWidth = chip.measuredWidth + dpToPx(8)
            if (currentRow == null || currentRowWidth + chipWidth > availWidthPx) {
                currentRow = newRow()
                currentRowWidth = 0
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dpToPx(8)
            }
            currentRow.addView(chip, lp)
            currentRowWidth += chipWidth
        }
    }

    private fun removeShelfFromBook(shelfName: String) {
        val book = currentBook ?: return
        val newTags = com.nightread.app.data.BookShelvesHelper.removeShelf(book.tags, shelfName)
        val updated = book.copy(tags = newTags)
        lifecycleScope.launch {
            val db = AppDatabase.getDatabase(this@BookDetailActivity)
            withContext(Dispatchers.IO) {
                db.bookDao().updateBook(updated)
                com.nightread.app.data.BookMetadataSyncStore.recordTagsChange(applicationContext, updated.sha1)
            }
            currentBook = updated
            renderShelvesAndStatus(updated)
            CustomToast.show(this@BookDetailActivity, "Убрано с полки «$shelfName»")
        }
    }

    private fun showAddShelfDialog() {
        val book = currentBook ?: return
        lifecycleScope.launch {
            val allBooks = withContext(Dispatchers.IO) {
                AppDatabase.getDatabase(this@BookDetailActivity).bookDao().getAllBooksSync()
            }
            val existingShelves = com.nightread.app.data.BookShelvesHelper.collectAllShelves(allBooks)
            val suggestions = (existingShelves + com.nightread.app.data.BookShelvesHelper.DEFAULT_PRESET_SHELVES)
                .distinctBy { it.lowercase(Locale.ROOT) }
            val selected = com.nightread.app.data.BookShelvesHelper.parseShelves(book.tags).toMutableList()

            val container = LinearLayout(this@BookDetailActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            val pillsHolder = LinearLayout(this@BookDetailActivity).apply {
                orientation = LinearLayout.VERTICAL
            }

            fun rebuildSuggestionPills() {
                pillsHolder.removeAllViews()
                val availW = (resources.displayMetrics.widthPixels - dpToPx(108)).coerceAtLeast(dpToPx(180))
                var row: LinearLayout? = null
                var rowW = 0
                for (name in suggestions) {
                    val isSelected = selected.any { it.equals(name, ignoreCase = true) }
                    val tv = TextView(this@BookDetailActivity).apply {
                        text = if (isSelected) "✓ $name" else "+ $name"
                        textSize = 13f
                        setTypeface(null, if (isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                        setPadding(dpToPx(12), dpToPx(7), dpToPx(12), dpToPx(7))
                        stylePill(this, isSelected)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            val idx = selected.indexOfFirst { it.equals(name, ignoreCase = true) }
                            if (idx >= 0) selected.removeAt(idx) else selected.add(name)
                            rebuildSuggestionPills()
                        }
                    }
                    tv.measure(
                        View.MeasureSpec.makeMeasureSpec(availW, View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                    )
                    val w = tv.measuredWidth + dpToPx(8)
                    if (row == null || rowW + w > availW) {
                        row = LinearLayout(this@BookDetailActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dpToPx(8) }
                        }.also { pillsHolder.addView(it) }
                        rowW = 0
                    }
                    row.addView(
                        tv,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dpToPx(8) }
                    )
                    rowW += w
                }
            }
            rebuildSuggestionPills()
            container.addView(pillsHolder)

            val etNewShelf = GlassDialogHelper.makeInput(
                context = this@BookDetailActivity,
                hint = getString(R.string.shelf_input_hint)
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpToPx(6) }
            }
            container.addView(etNewShelf)

            GlassDialogHelper.showDialog(
                context = this@BookDetailActivity,
                title = getString(R.string.shelf_dialog_title),
                iconRes = R.drawable.ic_pin,
                contentView = container,
                positiveText = getString(R.string.shelf_save_action),
                onPositive = {
                    val customName = com.nightread.app.data.BookShelvesHelper.sanitizeShelfName(etNewShelf.text?.toString().orEmpty())
                    if (customName.isNotEmpty() && selected.none { it.equals(customName, ignoreCase = true) }) {
                        selected.add(customName)
                    }
                    val newTags = com.nightread.app.data.BookShelvesHelper.formatShelves(selected)
                    val latest = currentBook ?: book
                    val updated = latest.copy(tags = newTags)
                    lifecycleScope.launch {
                        val db = AppDatabase.getDatabase(this@BookDetailActivity)
                        withContext(Dispatchers.IO) {
                            db.bookDao().updateBook(updated)
                            com.nightread.app.data.BookMetadataSyncStore.recordTagsChange(applicationContext, updated.sha1)
                        }
                        currentBook = updated
                        renderShelvesAndStatus(updated)
                        CustomToast.show(this@BookDetailActivity, getString(R.string.shelf_updated_toast))
                    }
                },
                negativeText = getString(R.string.cancel)
            )
        }
    }

    private fun applyQuickReadingStatus(target: com.nightread.app.data.BookReadingStatus.ReadingCategory) {
        val book = currentBook ?: return
        val currentCat = com.nightread.app.data.BookReadingStatus.getCategory(book)
        if (currentCat == target) return

        fun persistStatusUpdate(updated: BookEntity, clearPrefs: Boolean, toastMsg: String) {
            lifecycleScope.launch {
                val db = AppDatabase.getDatabase(this@BookDetailActivity)
                withContext(Dispatchers.IO) {
                    db.bookDao().updateProgressAndPage(
                        sha1 = updated.sha1,
                        charOffset = updated.currentProgressChar,
                        pageIndex = updated.currentPageIndex,
                        totalChars = updated.totalCharacters,
                        timestamp = updated.lastReadTime
                    )
                    val sp = getSharedPreferences("reader_prefs", MODE_PRIVATE)
                    if (clearPrefs) {
                        sp.edit()
                            .remove("book_page_${updated.sha1}")
                            .remove("book_char_offset_${updated.sha1}")
                            .remove("book_last_timestamp_${updated.sha1}")
                            .apply()
                        runCatching {
                            com.nightread.app.data.SafeProgressManager.getInstance(applicationContext)
                                .clearProgress(updated.sha1)
                        }
                    } else {
                        sp.edit()
                            .putInt("book_page_${updated.sha1}", updated.currentPageIndex)
                            .putInt("book_char_offset_${updated.sha1}", updated.currentProgressChar)
                            .putLong("book_last_timestamp_${updated.sha1}", updated.lastReadTime)
                            .apply()
                        runCatching {
                            com.nightread.app.data.SafeProgressManager.getInstance(applicationContext)
                                .saveProgressWithTimestamp(
                                    bookId = updated.sha1,
                                    pageIndex = updated.currentPageIndex,
                                    totalPages = 0,
                                    textOffset = updated.currentProgressChar,
                                    timestamp = updated.lastReadTime
                                )
                        }
                    }
                }
                currentBook = updated
                tvProgress.text = formatProgressSummary(updated)
                renderShelvesAndStatus(updated)
                CustomToast.show(this@BookDetailActivity, toastMsg)
            }
        }

        when (target) {
            com.nightread.app.data.BookReadingStatus.ReadingCategory.UNREAD -> {
                GlassDialogHelper.showDialog(
                    context = this,
                    title = getString(R.string.status_reset_title),
                    message = getString(R.string.status_reset_message),
                    iconRes = R.drawable.ic_action_delete,
                    iconTint = GlassDialogHelper.WARNING,
                    positiveText = getString(R.string.status_reset_confirm),
                    positiveDestructive = true,
                    onPositive = {
                        val updated = book.copy(
                            currentProgressChar = 0,
                            currentPageIndex = 0,
                            lastReadTime = 0L
                        )
                        persistStatusUpdate(updated, true, getString(R.string.status_set_unread_toast))
                    },
                    negativeText = getString(R.string.cancel)
                )
            }
            com.nightread.app.data.BookReadingStatus.ReadingCategory.READING -> {
                val safeTotal = maxOf(book.totalCharacters, 1000)
                val newChar = if (currentCat == com.nightread.app.data.BookReadingStatus.ReadingCategory.FINISHED) {
                    (safeTotal / 2).coerceAtLeast(1)
                } else {
                    maxOf(book.currentProgressChar, 1)
                }
                val updated = book.copy(
                    totalCharacters = safeTotal,
                    currentProgressChar = newChar,
                    lastReadTime = System.currentTimeMillis()
                )
                persistStatusUpdate(updated, false, getString(R.string.status_set_reading_toast))
            }
            com.nightread.app.data.BookReadingStatus.ReadingCategory.FINISHED -> {
                val safeTotal = maxOf(book.totalCharacters, 1000)
                val updated = book.copy(
                    totalCharacters = safeTotal,
                    currentProgressChar = safeTotal,
                    lastReadTime = System.currentTimeMillis()
                )
                persistStatusUpdate(updated, false, getString(R.string.status_set_finished_toast))
            }
        }
    }

    private fun showEditBookDialog() {
        val book = currentBook ?: return
        var pendingPickedCoverUri: Uri? = null
        var pendingClearCover = false

        fun makeFieldLabel(label: String): TextView {
            return TextView(this).apply {
                text = label
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(GlassDialogHelper.GOLD)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dpToPx(10)
                    bottomMargin = dpToPx(4)
                }
            }
        }

        val rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // --- Cover Preview & Picker Row ---
        val coverCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(14).toFloat()
                setColor(Color.parseColor("#18FFFFFF"))
                setStroke(dpToPx(1), Color.parseColor("#2AFFFFFF"))
            }
            setPadding(dpToPx(12), dpToPx(10), dpToPx(12), dpToPx(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(4)
            }
        }

        val coverFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dpToPx(64), dpToPx(92)).apply {
                marginEnd = dpToPx(12)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(Color.parseColor("#CC141B2D"))
                setStroke(dpToPx(1), Color.parseColor("#55E5C07B"))
            }
            clipToOutline = true
        }
        val ivPreview = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val tvPreviewLetter = TextView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(GlassDialogHelper.GOLD)
            text = book.title.take(1).uppercase(Locale.ROOT).ifEmpty { "?" }
        }
        coverFrame.addView(ivPreview)
        coverFrame.addView(tvPreviewLetter)

        val coverControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvCoverStatus = TextView(this).apply {
            text = getString(R.string.book_edit_cover_label)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(GlassDialogHelper.TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(8)
            }
        }
        val coverBtnsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val btnPickCover = TextView(this).apply {
            text = getString(R.string.book_edit_cover_pick)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dpToPx(10), dpToPx(7), dpToPx(10), dpToPx(7))
            stylePill(this, selected = true)
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dpToPx(8)
            }
        }
        val btnResetCover = TextView(this).apply {
            text = getString(R.string.book_edit_cover_reset)
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dpToPx(10), dpToPx(7), dpToPx(10), dpToPx(7))
            stylePill(this, selected = false)
            isClickable = true
            isFocusable = true
        }
        coverBtnsRow.addView(btnPickCover)
        coverBtnsRow.addView(btnResetCover)
        coverControls.addView(tvCoverStatus)
        coverControls.addView(coverBtnsRow)
        coverCard.addView(coverFrame)
        coverCard.addView(coverControls)
        rootContainer.addView(coverCard)

        fun refreshCoverPreview() {
            when {
                pendingPickedCoverUri != null -> {
                    tvPreviewLetter.visibility = View.GONE
                    ivPreview.load(pendingPickedCoverUri)
                    tvCoverStatus.text = getString(R.string.book_edit_cover_selected)
                }
                pendingClearCover -> {
                    ivPreview.setImageDrawable(null)
                    tvPreviewLetter.visibility = View.VISIBLE
                    tvCoverStatus.text = getString(R.string.book_edit_cover_reset_hint)
                }
                !book.coverPath.isNullOrBlank() && File(book.coverPath).exists() -> {
                    tvPreviewLetter.visibility = View.GONE
                    ivPreview.load(File(book.coverPath))
                    tvCoverStatus.text = getString(R.string.book_edit_cover_label)
                }
                else -> {
                    ivPreview.setImageDrawable(null)
                    tvPreviewLetter.visibility = View.VISIBLE
                    tvCoverStatus.text = getString(R.string.book_edit_cover_label)
                }
            }
        }
        refreshCoverPreview()

        onCoverPickedCallback = { uri ->
            if (uri != null) {
                pendingPickedCoverUri = uri
                pendingClearCover = false
                refreshCoverPreview()
            }
        }
        btnPickCover.setOnClickListener {
            runCatching { pickCoverLauncher.launch("image/*") }
        }
        btnResetCover.setOnClickListener {
            pendingPickedCoverUri = null
            pendingClearCover = true
            refreshCoverPreview()
        }

        // --- Editable Metadata Inputs ---
        rootContainer.addView(makeFieldLabel(getString(R.string.book_edit_field_title)))
        val etTitle = GlassDialogHelper.makeInput(
            context = this,
            initialText = book.title,
            hint = getString(R.string.book_edit_field_title),
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        )
        rootContainer.addView(etTitle)

        rootContainer.addView(makeFieldLabel(getString(R.string.book_edit_field_author)))
        val etAuthor = GlassDialogHelper.makeInput(
            context = this,
            initialText = book.author?.takeIf { it.isNotBlank() && it != "Неизвестен" }.orEmpty(),
            hint = getString(R.string.book_edit_field_author),
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        )
        rootContainer.addView(etAuthor)

        val seriesLabelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpToPx(10)
                bottomMargin = dpToPx(4)
            }
        }
        val tvSeriesLbl = TextView(this).apply {
            text = getString(R.string.book_edit_field_series)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(GlassDialogHelper.GOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvIndexLbl = TextView(this).apply {
            text = getString(R.string.book_edit_field_series_index)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(GlassDialogHelper.GOLD)
            layoutParams = LinearLayout.LayoutParams(dpToPx(86), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        seriesLabelRow.addView(tvSeriesLbl)
        seriesLabelRow.addView(tvIndexLbl)
        rootContainer.addView(seriesLabelRow)

        val seriesInputsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val etSeries = GlassDialogHelper.makeInput(
            context = this,
            initialText = book.series.orEmpty(),
            hint = getString(R.string.book_edit_field_series),
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpToPx(8)
            }
        }
        val etSeriesIndex = GlassDialogHelper.makeInput(
            context = this,
            initialText = book.seriesIndex?.takeIf { it > 0 }?.toString().orEmpty(),
            hint = "№",
            inputTypeFlags = InputType.TYPE_CLASS_NUMBER
        ).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dpToPx(86), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        seriesInputsRow.addView(etSeries)
        seriesInputsRow.addView(etSeriesIndex)
        rootContainer.addView(seriesInputsRow)

        val btnAutoSeries = TextView(this).apply {
            text = getString(R.string.book_edit_auto_series)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(dpToPx(12), dpToPx(6), dpToPx(12), dpToPx(6))
            stylePill(this, selected = true)
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpToPx(8)
            }
            setOnClickListener {
                val match = SeriesRecognitionEngine.extractSeries(
                    title = etTitle.text?.toString().orEmpty(),
                    filename = book.filePath?.substringAfterLast('/')
                )
                if (match != null) {
                    etSeries.setText(match.seriesName)
                    match.seriesIndex?.let { idx ->
                        etSeriesIndex.setText(idx.toInt().toString())
                    }
                } else {
                    CustomToast.show(this@BookDetailActivity, getString(R.string.book_edit_auto_series_not_found))
                }
            }
        }
        rootContainer.addView(btnAutoSeries)

        rootContainer.addView(makeFieldLabel(getString(R.string.book_edit_field_language)))
        val etLanguage = GlassDialogHelper.makeInput(
            context = this,
            initialText = book.language ?: "ru",
            hint = "ru / en / de",
            inputTypeFlags = InputType.TYPE_CLASS_TEXT
        )
        rootContainer.addView(etLanguage)

        rootContainer.addView(makeFieldLabel(getString(R.string.book_edit_field_annotation)))
        val etAnnotation = GlassDialogHelper.makeInput(
            context = this,
            initialText = book.annotation?.takeIf { it != "Аннотация отсутствует" }.orEmpty(),
            hint = getString(R.string.book_edit_field_annotation),
            inputTypeFlags = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            singleLine = false,
            minLines = 3,
            maxLines = 6
        )
        rootContainer.addView(etAnnotation)

        val scrollView = NestedScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            addView(rootContainer)
            post {
                val maxH = (resources.displayMetrics.heightPixels * 0.56f).toInt()
                if (height > maxH) {
                    layoutParams = layoutParams.apply { height = maxH }
                }
            }
        }

        val dialog = GlassDialogHelper.buildDialog(
            context = this,
            title = getString(R.string.book_edit_title),
            iconRes = R.drawable.ic_action_edit,
            contentView = scrollView,
            positiveText = getString(R.string.shelf_save_action),
            positiveAutoDismiss = false,
            onPositive = { dlg ->
                val newTitle = etTitle.text?.toString()?.trim().orEmpty()
                if (newTitle.isEmpty()) {
                    CustomToast.show(this@BookDetailActivity, getString(R.string.book_edit_empty_title_error))
                    return@buildDialog
                }
                val newAuthor = etAuthor.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "Неизвестен"
                val newSeries = etSeries.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val newSeriesIndex = etSeriesIndex.text?.toString()?.trim()?.toIntOrNull()?.takeIf { it > 0 }
                val newLanguage = etLanguage.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "ru"
                val newAnnotation = etAnnotation.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }

                val pickedUri = pendingPickedCoverUri
                val shouldClearCover = pendingClearCover

                lifecycleScope.launch {
                    val savedOk = withContext(Dispatchers.IO) {
                        runCatching {
                            val db = AppDatabase.getDatabase(this@BookDetailActivity)
                            val latest = db.bookDao().getBookBySha1(book.sha1) ?: book
                            val resolvedCoverPath = when {
                                pickedUri != null -> saveCustomCoverFromUri(pickedUri, book.sha1) ?: latest.coverPath
                                shouldClearCover -> {
                                    deleteCustomCoversForSha1(book.sha1, latest.coverPath)
                                    null
                                }
                                else -> latest.coverPath
                            }
                            val coverAction = when {
                                pickedUri != null && resolvedCoverPath != null && resolvedCoverPath != latest.coverPath ->
                                    com.nightread.app.data.BookMetadataSyncStore.CoverAction.CUSTOM
                                shouldClearCover ->
                                    com.nightread.app.data.BookMetadataSyncStore.CoverAction.CLEARED
                                else ->
                                    com.nightread.app.data.BookMetadataSyncStore.CoverAction.UNCHANGED
                            }
                            val updated = latest.copy(
                                title = newTitle,
                                author = newAuthor,
                                series = newSeries,
                                seriesIndex = if (newSeries != null) newSeriesIndex else null,
                                language = newLanguage,
                                annotation = newAnnotation,
                                coverPath = resolvedCoverPath
                            )
                            db.bookDao().updateBook(updated)
                            com.nightread.app.data.BookMetadataSyncStore.recordMetadataEdit(
                                applicationContext,
                                updated,
                                coverAction
                            )
                            com.nightread.app.data.ReaderDocumentCache.invalidate(book.sha1)
                            com.nightread.app.util.LauncherShortcutHelper.refresh(applicationContext)
                        }.isSuccess
                    }
                    if (savedOk) {
                        dlg.dismiss()
                        CustomToast.show(this@BookDetailActivity, getString(R.string.book_edit_saved_toast))
                        loadBookData()
                    } else {
                        CustomToast.show(this@BookDetailActivity, getString(R.string.book_edit_save_error_toast))
                    }
                }
            },
            negativeText = getString(R.string.cancel)
        )
        dialog.setOnDismissListener {
            onCoverPickedCallback = null
        }
        dialog.show()
        GlassDialogHelper.applyGlassWindow(dialog)
    }

    private fun deleteCustomCoversForSha1(sha1: String, currentCoverPath: String?) {
        val coversDir = File(filesDir, "covers")
        if (coversDir.exists()) {
            coversDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("${sha1}_custom_") || file.name == "${sha1}.jpg") {
                    runCatching { file.delete() }
                }
            }
        }
        if (!currentCoverPath.isNullOrBlank()) {
            val f = File(currentCoverPath)
            if (f.exists() && f.parentFile?.absolutePath == coversDir.absolutePath) {
                runCatching { f.delete() }
            }
        }
    }

    private fun saveCustomCoverFromUri(uri: Uri, sha1: String): String? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val maxEdge = 1024
            var sampleSize = 1
            while ((boundsOpts.outWidth / sampleSize) > maxEdge * 2 || (boundsOpts.outHeight / sampleSize) > maxEdge * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val scaled = if (decoded.width > maxEdge || decoded.height > maxEdge) {
                val ratio = minOf(maxEdge.toFloat() / decoded.width, maxEdge.toFloat() / decoded.height)
                val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val coversDir = File(filesDir, "covers")
            if (!coversDir.exists()) coversDir.mkdirs()
            coversDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("${sha1}_custom_")) {
                    runCatching { file.delete() }
                }
            }
            val outFile = File(coversDir, "${sha1}_custom_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            if (!scaled.isRecycled) scaled.recycle()
            outFile.absolutePath
        } catch (e: Exception) {
            Log.e("BookDetailActivity", "Failed to save custom cover from uri=$uri", e)
            null
        }
    }

    private fun adjustAlpha(color: Int, factor: Float): Int {
        val alpha = Math.round(Color.alpha(color) * factor)
        val red = Color.red(color)
        val green = Color.green(color)
        val blue = Color.blue(color)
        return Color.argb(alpha, red, green, blue)
    }
}