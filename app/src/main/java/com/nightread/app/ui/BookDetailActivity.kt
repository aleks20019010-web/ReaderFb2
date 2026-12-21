package com.nightread.app.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.Toolbar
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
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
    private lateinit var ivDelete: ImageView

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
        ivDelete = findViewById(R.id.ivDelete)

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

        ivDelete.setOnClickListener {
            showDeleteConfirmation()
        }
    }

    private fun toggleFavorite() {
        val book = currentBook ?: return
        val updated = book.copy(isFavorite = !book.isFavorite)
        animateFavoriteIcon()
        lifecycleScope.launch {
            val db = AppDatabase.getDatabase(this@BookDetailActivity)
            withContext(Dispatchers.IO) {
                db.bookDao().updateBook(updated)
            }
            currentBook = updated
            updateFavoriteIcon(updated.isFavorite)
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
            }
            currentBook = updated
            updateWantToReadIcon(updated.isWantToRead)
        }
    }

    private fun updateFavoriteIcon(isFav: Boolean) {
        if (isFav) {
            ivFavorite.setImageResource(android.R.drawable.btn_star_big_on)
            ivFavorite.setColorFilter(Color.parseColor("#FF5C5C"))
        } else {
            ivFavorite.setImageResource(android.R.drawable.btn_star_big_off)
            ivFavorite.setColorFilter(Color.parseColor("#8E8E93"))
        }
    }

    private fun updateWantToReadIcon(isWantToRead: Boolean) {
        if (isWantToRead) {
            ivWantToRead.setImageResource(R.drawable.ic_pin_filled)
            ivWantToRead.setColorFilter(Color.parseColor("#FF5C5C"))
        } else {
            ivWantToRead.setImageResource(R.drawable.ic_pin)
            ivWantToRead.setColorFilter(Color.parseColor("#8E8E93"))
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

                val authorName = book.author ?: "Неизвестен"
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
                    else -> langCode
                }
                tvLanguage.text = displayLanguage

                val percent = com.nightread.app.data.BookReadingStatus.displayProgressPercent(book)
                val isFinished = com.nightread.app.data.BookReadingStatus.isFinished(book)
                val isStarted = com.nightread.app.data.BookReadingStatus.hasStartedReading(book)
                val formattedDate = if (book.lastReadTime > 0L) {
                    val sdf = SimpleDateFormat("d MMMM yyyy г. HH:mm", Locale("ru"))
                    sdf.format(Date(book.lastReadTime))
                } else {
                    null
                }
                tvProgress.text = when {
                    isFinished -> if (formattedDate != null) "Прочитано (100%), $formattedDate" else "Прочитано (100%)"
                    isStarted && book.currentPageIndex > 0 -> if (formattedDate != null) {
                        "Стр. ${book.currentPageIndex + 1} ($percent%), $formattedDate"
                    } else {
                        "Стр. ${book.currentPageIndex + 1} ($percent%)"
                    }
                    isStarted -> if (formattedDate != null) "$percent%, $formattedDate" else "$percent%"
                    else -> "Не начата (0%)"
                }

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
                } else if (!book.filePath.isNullOrEmpty() && File(book.filePath).exists() && com.nightread.app.data.BookFormatHelper.isWebViewBook(book.filePath)) {
                    ivCover.setImageDrawable(null)
                    tvCoverLetter.visibility = View.VISIBLE
                    tvCoverLetter.text = if (book.title.isNotEmpty()) book.title.take(1).uppercase(Locale.ROOT) else "?"
                    lifecycleScope.launch(Dispatchers.IO) {
                        val bookFile = File(book.filePath)
                        val extractedCover = if (book.filePath.endsWith(".epub", ignoreCase = true)) {
                            val metadata = com.nightread.app.data.EpubIdentifierHelper.getEpubMetadata(bookFile)
                            com.nightread.app.data.EpubIdentifierHelper.extractAndSaveEpubCover(bookFile, metadata?.coverPath, book.sha1, this@BookDetailActivity)
                        } else if (
                            book.filePath.endsWith(".html", ignoreCase = true) ||
                            book.filePath.endsWith(".htm", ignoreCase = true) ||
                            book.filePath.endsWith(".md", ignoreCase = true) ||
                            book.filePath.endsWith(".docx", ignoreCase = true) ||
                            book.filePath.endsWith(".doc", ignoreCase = true)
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
                finish()
            }
        }
    }

    private fun setupAnnotation(book: BookEntity, db: AppDatabase) {
        val dbAnnotation = book.annotation

        if (!dbAnnotation.isNullOrEmpty() && dbAnnotation != "Аннотация отсутствует") {
            tvAnnotation.text = dbAnnotation
            checkAnnotationLength()
        } else if (!book.filePath.isNullOrEmpty() && File(book.filePath).exists()) {
            tvAnnotation.text = "Загрузка аннотации..."
            lifecycleScope.launch(Dispatchers.Default) {
                val fileAnnotation = readAnnotationFromFile(book.filePath)
                withContext(Dispatchers.Main) {
                    if (!fileAnnotation.isNullOrEmpty()) {
                        tvAnnotation.text = fileAnnotation
                        checkAnnotationLength()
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
        val textPrimaryColor = Color.WHITE
        val textSecondaryColor = Color.parseColor("#B8A0C8")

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

    private fun adjustAlpha(color: Int, factor: Float): Int {
        val alpha = Math.round(Color.alpha(color) * factor)
        val red = Color.red(color)
        val green = Color.green(color)
        val blue = Color.blue(color)
        return Color.argb(alpha, red, green, blue)
    }
}