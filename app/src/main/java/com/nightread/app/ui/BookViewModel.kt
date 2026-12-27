package com.nightread.app.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookDao
import com.nightread.app.data.BookDeduplicator
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookMetadataSyncStore
import com.nightread.app.data.BookReadingStatus
import com.nightread.app.data.BookRecommendationEngine
import com.nightread.app.data.BookShelvesHelper
import com.nightread.app.data.LibraryFlagsSyncStore
import com.nightread.app.data.RecommendationSignalStore
import com.nightread.app.data.SafeProgressManager
import com.nightread.app.data.SettingsManager
import com.nightread.app.scanner.LibraryScanner
import com.nightread.app.scanner.ScannerPreferences
import com.nightread.app.service.NewBookScanState
import com.nightread.app.service.ScannerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class BookViewModel(application: Application) : AndroidViewModel(application) {
    private val database: AppDatabase by lazy { AppDatabase.getDatabase(application) }
    private val bookDao: BookDao by lazy { database.bookDao() }
    private var currentScanJob: kotlinx.coroutines.Job? = null

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sortOption = MutableStateFlow(SettingsManager.getSortOption(application))
    val sortOption: StateFlow<String> = _sortOption.asStateFlow()

    private val _groupBySeries = MutableStateFlow(SettingsManager.isLibrarySeriesGroupingEnabled(application))
    val groupBySeries: StateFlow<Boolean> = _groupBySeries.asStateFlow()

    init {
        viewModelScope.launch {
            SettingsManager.settingsChanged.collect {
                val persistedSort = SettingsManager.getSortOption(getApplication())
                if (_sortOption.value != persistedSort) {
                    _sortOption.value = persistedSort
                }
                val persistedGroup = SettingsManager.isLibrarySeriesGroupingEnabled(getApplication())
                if (_groupBySeries.value != persistedGroup) {
                    _groupBySeries.value = persistedGroup
                }
            }
        }
    }

    val scanState: StateFlow<ScannerState> = NewBookScanState.state

    val isScanning: Boolean
        get() = NewBookScanState.state.value.isScanning ||
            runCatching { LibraryScanner.getInstance(getApplication<Application>().applicationContext, bookDao).isScanning }.getOrDefault(false)

    val scanProgressText: String
        get() = NewBookScanState.state.value.status

    val allBooks: Flow<List<BookEntity>> = bookDao.getAllBooks()

    private val notesCountByBookFlow: Flow<Map<String, Int>> = database.noteDao()
        .getAllNotes()
        .map { notes ->
            val counts = HashMap<String, Int>()
            for (note in notes) {
                counts[note.bookId] = (counts[note.bookId] ?: 0) + 1
            }
            counts
        }
        .distinctUntilChanged()

    val recommendationSnapshot: StateFlow<BookRecommendationEngine.RecommendationSnapshot> = combine(
        allBooks.distinctUntilChanged { oldList, newList ->
            recommendationSignature(oldList) == recommendationSignature(newList)
        },
        notesCountByBookFlow,
        RecommendationSignalStore.signalVersion
    ) { books, notesCounts, _ ->
        val signals = RecommendationSignalStore.getSnapshot(getApplication())
        BookRecommendationEngine.buildSnapshot(
            allBooks = books,
            notesCountByBookId = notesCounts,
            signals = signals
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = BookRecommendationEngine.RecommendationSnapshot.EMPTY
        )

    val recommendedBooks: StateFlow<List<BookEntity>> = recommendationSnapshot
        .map { it.drawerRecommendations }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    fun recordRecommendationExposure(topSha1s: List<String>) {
        if (topSha1s.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            RecommendationSignalStore.recordTopExposures(getApplication(), topSha1s)
        }
    }

    private fun recommendationSignature(books: List<BookEntity>): Int {
        var h = books.size
        for (b in books) {
            h = 31 * h + b.sha1.hashCode()
            h = 31 * h + b.title.hashCode()
            h = 31 * h + (b.author?.hashCode() ?: 0)
            h = 31 * h + (b.annotation?.length ?: 0)
            h = 31 * h + (b.summary?.length ?: 0)
            h = 31 * h + (b.series?.hashCode() ?: 0)
            h = 31 * h + (b.seriesIndex ?: 0)
            h = 31 * h + b.category.hashCode()
            h = 31 * h + (b.language?.hashCode() ?: 0)
            h = 31 * h + if (b.isFavorite) 1 else 0
            h = 31 * h + if (b.isWantToRead) 1 else 0
            h = 31 * h + b.currentProgressChar
            h = 31 * h + b.totalCharacters
            h = 31 * h + (b.lastReadTime xor (b.lastReadTime ushr 32)).toInt()
        }
        return h
    }

    val searchedBooks: Flow<List<BookEntity>> = _searchQuery.flatMapLatest { query ->
        if (query.isBlank()) {
            allBooks
        } else {
            bookDao.searchBooks("%$query%")
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSortOption(option: String) {
        _sortOption.value = option
        SettingsManager.setSortOption(getApplication(), option)
    }

    fun setGroupBySeries(enabled: Boolean) {
        _groupBySeries.value = enabled
        SettingsManager.setLibrarySeriesGroupingEnabled(getApplication(), enabled)
    }

    fun toggleGroupBySeries(): Boolean {
        val next = !_groupBySeries.value
        setGroupBySeries(next)
        return next
    }

    fun sortBooks(books: List<BookEntity>, sortOption: String): List<BookEntity> {
        return com.nightread.app.data.BookSortingHelper.sortBooks(books, sortOption)
    }

    fun openBook(book: BookEntity, context: Context? = null) {
        RecommendationSignalStore.recordBookOpened(getApplication(), book.sha1)
        if (context == null) return
        val intent = android.content.Intent(context, BookDetailActivity::class.java).apply {
            putExtra("BOOK_SHA1", book.sha1)
        }
        context.startActivity(intent)
    }

    private fun sanitizeBookExtension(displayName: String): String {
        val lower = displayName.trim().lowercase()
        return when {
            lower.endsWith(".fb2.zip") -> "fb2.zip"
            lower.endsWith(".fb3.zip") -> "fb3.zip"
            lower.contains(".") -> {
                val raw = lower.substringAfterLast(".").replace(Regex("[^a-z0-9]"), "")
                if (raw.isNotEmpty() && raw.length <= 8) raw else "fb2"
            }
            else -> "fb2"
        }
    }

    private fun cleanBookTitleFromName(displayName: String): String {
        val trimmed = displayName.trim()
        return when {
            trimmed.lowercase().endsWith(".fb2.zip") -> trimmed.dropLast(8)
            trimmed.lowercase().endsWith(".fb3.zip") -> trimmed.dropLast(8)
            trimmed.contains(".") -> trimmed.substringBeforeLast(".")
            else -> trimmed
        }.ifBlank { "Импортированная книга" }
    }

    fun importBooksFromUris(uris: List<Uri>, context: Context, callback: ((Int, Int) -> Unit)? = null) {
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            var successCount = 0
            val total = uris.size
            val contentResolver = appContext.contentResolver
            val booksDir = File(appContext.filesDir, "books").apply { if (!exists()) mkdirs() }
            val scanner = LibraryScanner.getInstance(appContext, bookDao)
            val dedupIndex = com.nightread.app.data.BookDeduplicationIndex(
                try { bookDao.getAllBooksSync() } catch (_: Throwable) { emptyList() }
            )

            for (uri in uris) {
                var tempFile: File? = null
                try {
                    var displayName = "imported_book"
                    try {
                        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                if (nameIdx >= 0) {
                                    val name = cursor.getString(nameIdx)
                                    if (!name.isNullOrBlank()) {
                                        displayName = name
                                    }
                                }
                            }
                        }
                    } catch (e: Throwable) {
                        Log.w("BookViewModel", "Could not get display name from URI", e)
                    }

                    val ext = sanitizeBookExtension(displayName)
                    if (ext == "txt") {
                        Log.d("BookViewModel", "Skipping unsupported .txt file: $displayName")
                        continue
                    }

                    tempFile = File.createTempFile("import_", ".$ext", appContext.cacheDir)
                    val inputStream = contentResolver.openInputStream(uri)
                    if (inputStream != null) {
                        inputStream.use { input ->
                            tempFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                    } else {
                        tempFile.delete()
                        continue
                    }

                    val parsedBook = scanner.processSingleFile(tempFile)
                    if (parsedBook == null) {
                        Log.w("BookViewModel", "Skipping unsupported or bookless file: $displayName")
                        tempFile.delete()
                        tempFile = null
                        continue
                    }

                    val bookTitle = if (parsedBook.title.isBlank() || parsedBook.title.startsWith("import_")) {
                        cleanBookTitleFromName(displayName)
                    } else {
                        parsedBook.title
                    }

                    val candidateBook = parsedBook.copy(
                        title = bookTitle,
                        filePath = displayName
                    )
                    val duplicateMatch = dedupIndex.findDuplicate(candidateBook)
                    if (duplicateMatch != null) {
                        val existingPath = duplicateMatch.existing.filePath
                        val existingFileExists = !existingPath.isNullOrBlank() && File(existingPath).exists()
                        if (existingFileExists) {
                            val merged = BookDeduplicator.mergeDuplicate(
                                duplicateMatch.existing,
                                candidateBook.copy(filePath = existingPath)
                            )
                            if (merged != duplicateMatch.existing) {
                                bookDao.updateBook(merged)
                                dedupIndex.addOrUpdate(merged)
                            }
                            tempFile.delete()
                            tempFile = null
                            Log.d("BookViewModel", "Skipped duplicate URI import (${duplicateMatch.reason}): $bookTitle")
                            continue
                        }
                    }

                    val permanentFile = File(booksDir, "${parsedBook.sha1}.$ext")
                    try {
                        tempFile.copyTo(permanentFile, overwrite = true)
                        tempFile.delete()
                    } catch (e: Throwable) {
                        tempFile.renameTo(permanentFile)
                    }
                    tempFile = null

                    val finalBook = parsedBook.copy(
                        filePath = permanentFile.absolutePath,
                        title = bookTitle
                    )
                    runCatching { database.deletedBookDao().deleteBySha1s(listOf(finalBook.sha1)) }
                    if (duplicateMatch != null) {
                        val merged = BookDeduplicator.mergeDuplicate(duplicateMatch.existing, finalBook)
                        bookDao.updateBook(merged)
                        dedupIndex.addOrUpdate(merged)
                        successCount++
                    } else {
                        bookDao.insertBook(finalBook)
                        dedupIndex.addOrUpdate(finalBook)
                        successCount++
                    }
                } catch (e: CancellationException) {
                    try { tempFile?.delete() } catch (_: Throwable) {}
                    throw e
                } catch (e: Throwable) {
                    Log.e("BookViewModel", "Error importing single URI: $uri", e)
                    try { tempFile?.delete() } catch (_: Throwable) {}
                }
            }
            withContext(Dispatchers.Main) {
                callback?.invoke(successCount, total)
            }
        }
    }

    fun deleteBook(
        book: BookEntity,
        context: Context? = null,
        deleteFromDevice: Boolean = false,
        onComplete: ((com.nightread.app.data.BookDeletionResult) -> Unit)? = null
    ) {
        deleteBooks(listOf(book), deleteFromDevice = deleteFromDevice, context = context, onComplete = onComplete)
    }

    fun deleteBooks(
        books: List<BookEntity>,
        deleteFromDevice: Boolean,
        context: Context? = null,
        onComplete: ((com.nightread.app.data.BookDeletionResult) -> Unit)? = null
    ) {
        val ctx = context?.applicationContext ?: getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val result = try {
                com.nightread.app.data.BookDeletionManager.deleteBooks(
                    context = ctx,
                    books = books,
                    deleteFromDevice = deleteFromDevice,
                    recordAsDeleted = true
                )
            } catch (e: Exception) {
                Log.e("BookViewModel", "Error deleting books", e)
                com.nightread.app.data.BookDeletionResult(0, 0, 0, books.size)
            }
            if (onComplete != null) {
                withContext(Dispatchers.Main) {
                    onComplete(result)
                }
            }
        }
    }

    fun batchApplyShelfUpdates(
        books: List<BookEntity>,
        shelvesToAdd: Set<String>,
        shelvesToRemove: Set<String>,
        favoriteOverride: Boolean? = null,
        wantToReadOverride: Boolean? = null,
        onComplete: ((Int) -> Unit)? = null
    ) {
        if (books.isEmpty()) {
            onComplete?.invoke(0)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val updatedList = ArrayList<BookEntity>(books.size)
            val tagsChangedSha1s = ArrayList<String>(books.size)
            for (book in books.distinctBy { it.sha1 }) {
                var nextTags = book.tags
                for (shelf in shelvesToRemove) {
                    nextTags = BookShelvesHelper.removeShelf(nextTags, shelf)
                }
                for (shelf in shelvesToAdd) {
                    nextTags = BookShelvesHelper.addShelf(nextTags, shelf)
                }
                val nextFav = favoriteOverride ?: book.isFavorite
                val nextWant = wantToReadOverride ?: book.isWantToRead
                if (nextTags != book.tags) {
                    tagsChangedSha1s.add(book.sha1)
                }
                if (nextTags != book.tags || nextFav != book.isFavorite || nextWant != book.isWantToRead) {
                    updatedList.add(
                        book.copy(
                            tags = nextTags,
                            isFavorite = nextFav,
                            isWantToRead = nextWant
                        )
                    )
                }
            }
            if (updatedList.isNotEmpty()) {
                updatedList.chunked(200).forEach { chunk ->
                    bookDao.updateBooks(chunk)
                }
                if (favoriteOverride != null || wantToReadOverride != null) {
                    LibraryFlagsSyncStore.recordBatchFlagChanges(
                        getApplication(),
                        updatedList.map { it.sha1 }
                    )
                }
                if (tagsChangedSha1s.isNotEmpty()) {
                    BookMetadataSyncStore.recordBatchTagsChanges(
                        getApplication(),
                        tagsChangedSha1s
                    )
                }
            }
            if (onComplete != null) {
                withContext(Dispatchers.Main) {
                    onComplete(updatedList.size)
                }
            }
        }
    }

    fun batchToggleFavorite(
        books: List<BookEntity>,
        onComplete: ((newState: Boolean, changedCount: Int) -> Unit)? = null
    ) {
        val unique = books.distinctBy { it.sha1 }
        if (unique.isEmpty()) {
            onComplete?.invoke(false, 0)
            return
        }
        val targetState = !unique.all { it.isFavorite }
        viewModelScope.launch(Dispatchers.IO) {
            val changed = unique.filter { it.isFavorite != targetState }
                .map { it.copy(isFavorite = targetState) }
            if (changed.isNotEmpty()) {
                changed.chunked(200).forEach { bookDao.updateBooks(it) }
                LibraryFlagsSyncStore.recordBatchFlagChanges(
                    getApplication(),
                    changed.map { it.sha1 }
                )
            }
            if (onComplete != null) {
                withContext(Dispatchers.Main) {
                    onComplete(targetState, changed.size)
                }
            }
        }
    }

    fun batchToggleWantToRead(
        books: List<BookEntity>,
        onComplete: ((newState: Boolean, changedCount: Int) -> Unit)? = null
    ) {
        val unique = books.distinctBy { it.sha1 }
        if (unique.isEmpty()) {
            onComplete?.invoke(false, 0)
            return
        }
        val targetState = !unique.all { it.isWantToRead }
        viewModelScope.launch(Dispatchers.IO) {
            val changed = unique.filter { it.isWantToRead != targetState }
                .map { it.copy(isWantToRead = targetState) }
            if (changed.isNotEmpty()) {
                changed.chunked(200).forEach { bookDao.updateBooks(it) }
                LibraryFlagsSyncStore.recordBatchFlagChanges(
                    getApplication(),
                    changed.map { it.sha1 }
                )
            }
            if (onComplete != null) {
                withContext(Dispatchers.Main) {
                    onComplete(targetState, changed.size)
                }
            }
        }
    }

    fun batchSetReadingStatus(
        books: List<BookEntity>,
        target: BookReadingStatus.ReadingCategory,
        onComplete: ((Int) -> Unit)? = null
    ) {
        val unique = books.distinctBy { it.sha1 }
        if (unique.isEmpty()) {
            onComplete?.invoke(0)
            return
        }
        val appContext = getApplication<Application>().applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val spEditor = appContext.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE).edit()
            val safeMgr = runCatching { SafeProgressManager.getInstance(appContext) }.getOrNull()
            val updatedList = ArrayList<BookEntity>(unique.size)

            for (book in unique) {
                val currentCat = BookReadingStatus.getCategory(book)
                if (currentCat == target) continue
                val updated = when (target) {
                    BookReadingStatus.ReadingCategory.UNREAD -> {
                        spEditor
                            .remove("book_page_${book.sha1}")
                            .remove("book_char_offset_${book.sha1}")
                            .remove("book_last_timestamp_${book.sha1}")
                        runCatching { safeMgr?.clearProgress(book.sha1) }
                        book.copy(
                            currentProgressChar = 0,
                            currentPageIndex = 0,
                            lastReadTime = 0L
                        )
                    }
                    BookReadingStatus.ReadingCategory.READING -> {
                        val safeTotal = maxOf(book.totalCharacters, 1000)
                        val newChar = if (currentCat == BookReadingStatus.ReadingCategory.FINISHED) {
                            (safeTotal / 2).coerceAtLeast(1)
                        } else {
                            maxOf(book.currentProgressChar, 1)
                        }
                        spEditor
                            .putInt("book_page_${book.sha1}", book.currentPageIndex)
                            .putInt("book_char_offset_${book.sha1}", newChar)
                            .putLong("book_last_timestamp_${book.sha1}", now)
                        runCatching {
                            safeMgr?.saveProgressWithTimestamp(
                                bookId = book.sha1,
                                pageIndex = book.currentPageIndex,
                                totalPages = 0,
                                textOffset = newChar,
                                timestamp = now
                            )
                        }
                        book.copy(
                            totalCharacters = safeTotal,
                            currentProgressChar = newChar,
                            lastReadTime = now
                        )
                    }
                    BookReadingStatus.ReadingCategory.FINISHED -> {
                        val safeTotal = maxOf(book.totalCharacters, 1000)
                        spEditor
                            .putInt("book_page_${book.sha1}", book.currentPageIndex)
                            .putInt("book_char_offset_${book.sha1}", safeTotal)
                            .putLong("book_last_timestamp_${book.sha1}", now)
                        runCatching {
                            safeMgr?.saveProgressWithTimestamp(
                                bookId = book.sha1,
                                pageIndex = book.currentPageIndex,
                                totalPages = 0,
                                textOffset = safeTotal,
                                timestamp = now
                            )
                        }
                        book.copy(
                            totalCharacters = safeTotal,
                            currentProgressChar = safeTotal,
                            lastReadTime = now
                        )
                    }
                }
                updatedList.add(updated)
            }
            spEditor.apply()
            if (updatedList.isNotEmpty()) {
                updatedList.chunked(200).forEach { bookDao.updateBooks(it) }
            }
            if (onComplete != null) {
                withContext(Dispatchers.Main) {
                    onComplete(updatedList.size)
                }
            }
        }
    }

    fun importBookFromUri(uri: Uri, context: Context, callback: ((Boolean, String) -> Unit)? = null) {
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            var tempFile: File? = null
            try {
                val contentResolver = appContext.contentResolver
                val booksDir = File(appContext.filesDir, "books").apply { if (!exists()) mkdirs() }
                
                var displayName = "imported_book"
                try {
                    contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (nameIdx >= 0) {
                                val name = cursor.getString(nameIdx)
                                if (!name.isNullOrBlank()) {
                                    displayName = name
                                }
                            }
                        }
                    }
                } catch (e: Throwable) {
                    Log.w("BookViewModel", "Could not get display name from URI", e)
                }

                val ext = sanitizeBookExtension(displayName)
                if (ext == "txt") {
                    withContext(Dispatchers.Main) { callback?.invoke(false, "Формат TXT не поддерживается библиотекой") }
                    return@launch
                }

                tempFile = File.createTempFile("import_", ".$ext", appContext.cacheDir)
                contentResolver.openInputStream(uri)?.use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                } ?: throw java.io.IOException("Cannot open input stream for URI: $uri")

                val scanner = LibraryScanner.getInstance(appContext, bookDao)
                val parsedBook = scanner.processSingleFile(tempFile)
                if (parsedBook == null) {
                    tempFile.delete()
                    tempFile = null
                    withContext(Dispatchers.Main) { callback?.invoke(false, "Файл не содержит поддерживаемую книгу (FB2, EPUB, FB3, MOBI)") }
                    return@launch
                }

                val bookTitle = if (parsedBook.title.isBlank() || parsedBook.title.startsWith("import_")) {
                    cleanBookTitleFromName(displayName)
                } else {
                    parsedBook.title
                }

                val candidateBook = parsedBook.copy(
                    title = bookTitle,
                    filePath = displayName
                )
                val existingBooks = try { bookDao.getAllBooksSync() } catch (_: Throwable) { emptyList() }
                val duplicateMatch = BookDeduplicator.findDuplicate(candidateBook, existingBooks)
                if (duplicateMatch != null) {
                    val existingPath = duplicateMatch.existing.filePath
                    val existingFileExists = !existingPath.isNullOrBlank() && File(existingPath).exists()
                    if (existingFileExists) {
                        val merged = BookDeduplicator.mergeDuplicate(
                            duplicateMatch.existing,
                            candidateBook.copy(filePath = existingPath)
                        )
                        if (merged != duplicateMatch.existing) {
                            bookDao.updateBook(merged)
                        }
                        tempFile.delete()
                        tempFile = null
                        withContext(Dispatchers.Main) { callback?.invoke(false, "Книга уже есть в библиотеке") }
                        return@launch
                    }
                }

                val permanentFile = File(booksDir, "${parsedBook.sha1}.$ext")
                try {
                    tempFile.copyTo(permanentFile, overwrite = true)
                    tempFile.delete()
                } catch (e: Throwable) {
                    tempFile.renameTo(permanentFile)
                }
                tempFile = null

                val finalBook = parsedBook.copy(
                    filePath = permanentFile.absolutePath,
                    title = bookTitle
                )
                runCatching { database.deletedBookDao().deleteBySha1s(listOf(finalBook.sha1)) }
                val isNew = bookDao.importOrUpdateBookReturningIsNew(finalBook)
                withContext(Dispatchers.Main) {
                    if (isNew) {
                        callback?.invoke(true, "Книга успешно добавлена")
                    } else {
                        callback?.invoke(true, "Книга обновлена в библиотеке")
                    }
                }
            } catch (e: CancellationException) {
                try { tempFile?.delete() } catch (_: Throwable) {}
                throw e
            } catch (e: Throwable) {
                Log.e("BookViewModel", "Error importing book from URI", e)
                try { tempFile?.delete() } catch (_: Throwable) {}
                withContext(Dispatchers.Main) { callback?.invoke(false, e.localizedMessage ?: "Ошибка импорта") }
            }
        }
    }

    fun clearScanCache() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                bookDao.deleteAllScannedFiles()
                database.bookCacheDao().deleteAll()
                database.deletedBookDao().deleteAllDeletedBooks()
                ScannerPreferences(getApplication<Application>().applicationContext).clearDuplicateSkippedCache()
            } catch (e: Exception) {
                Log.e("BookViewModel", "Error clearing cache", e)
            }
        }
    }

    fun clearLibrary() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                bookDao.deleteAllBooks()
                bookDao.deleteAllScannedFiles()
                database.bookCacheDao().deleteAll()
                database.deletedBookDao().deleteAllDeletedBooks()
                ScannerPreferences(getApplication<Application>().applicationContext).clearDuplicateSkippedCache()
            } catch (e: Exception) {
                Log.e("BookViewModel", "Error clearing library", e)
            }
        }
    }

    fun cancelAllScanningTasks() {
        try {
            val context = getApplication<Application>().applicationContext
            LibraryScanner.getInstance(context, bookDao).cancelScanning()
        } catch (e: Exception) {
            Log.e("BookViewModel", "Error stopping scanner instance", e)
        }
        currentScanJob?.cancel()
        currentScanJob = null
        com.nightread.app.service.AutoDiscoveryService.isManualScanning = false
        NewBookScanState.reset()
    }

    fun startLocalBookScan(rootPath: String = "/storage/emulated/0") {
        if (isScanning) {
            Log.d("BookViewModel", "Scan already in progress")
            return
        }
        
        try {
            val context = try {
                getApplication<Application>().applicationContext
            } catch (e: Exception) {
                Log.e("BookViewModel", "Failed to get application context", e)
                com.nightread.app.service.AutoDiscoveryService.isManualScanning = false
                return
            }
            
            val db = try {
                database
            } catch (e: Exception) {
                Log.e("BookViewModel", "Failed to get database", e)
                com.nightread.app.service.AutoDiscoveryService.isManualScanning = false
                return
            }
            
            val dao = try {
                db.bookDao()
            } catch (e: Exception) {
                Log.e("BookViewModel", "Failed to obtain BookDao", e)
                com.nightread.app.service.AutoDiscoveryService.isManualScanning = false
                return
            }
            
            com.nightread.app.service.AutoDiscoveryService.isManualScanning = true
            
            currentScanJob = viewModelScope.launch(Dispatchers.IO) {
                try {
                    val scanner = LibraryScanner.getInstance(context, dao)
                    scanner.scanBooks(force = true).join()
                    
                    Log.d("BookViewModel", "Book scan completed successfully")
                } catch (e: OutOfMemoryError) {
                    Log.e("BookViewModel", "Out of memory during scan", e)
                    System.gc()
                    withContext(Dispatchers.Main) {
                        try {
                            CustomToast.show(
                                context,
                                "Недостаточно памяти для сканирования",
                                android.widget.Toast.LENGTH_LONG
                            )
                        } catch (ignored: Exception) {}
                    }
                } catch (e: CancellationException) {
                    Log.d("BookViewModel", "Book scan cancelled")
                    throw e
                } catch (e: Throwable) {
                    Log.e("BookViewModel", "Error during book scan", e)
                    withContext(Dispatchers.Main) {
                        try {
                            CustomToast.show(
                                context,
                                "Ошибка при сканировании: ${e.localizedMessage ?: "неизвестная ошибка"}",
                                android.widget.Toast.LENGTH_LONG
                            )
                        } catch (ignored: Throwable) {}
                    }
                } finally {
                    com.nightread.app.service.AutoDiscoveryService.isManualScanning = false
                }
            }
        } catch (e: Throwable) {
            Log.e("BookViewModel", "Unexpected error in startLocalBookScan", e)
            com.nightread.app.service.AutoDiscoveryService.isManualScanning = false
        }
    }

    fun startIncrementalBookScan(silent: Boolean = false) {
        if (isScanning) {
            Log.d("BookViewModel", "Incremental scan already in progress")
            return
        }
        
        try {
            val context = try {
                getApplication<Application>().applicationContext
            } catch (e: Throwable) {
                Log.e("BookViewModel", "Failed to get application context", e)
                return
            }
            
            val db = try {
                database
            } catch (e: Throwable) {
                Log.e("BookViewModel", "Failed to get database", e)
                return
            }
            
            val dao = try {
                db.bookDao()
            } catch (e: Throwable) {
                Log.e("BookViewModel", "Failed to obtain BookDao", e)
                return
            }
            
            currentScanJob = viewModelScope.launch(Dispatchers.IO) {
                try {
                    val scanner = LibraryScanner.getInstance(context, dao)
                    scanner.scanBooks(force = false, silent = silent).join()
                    
                    Log.d("BookViewModel", "Incremental book scan completed (silent=$silent)")
                } catch (e: OutOfMemoryError) {
                    Log.e("BookViewModel", "Out of memory during incremental scan", e)
                    System.gc()
                } catch (e: CancellationException) {
                    Log.d("BookViewModel", "Incremental scan cancelled")
                    throw e
                } catch (e: Throwable) {
                    Log.e("BookViewModel", "Error during incremental scan", e)
                }
            }
        } catch (e: Throwable) {
            Log.e("BookViewModel", "Unexpected error in startIncrementalBookScan", e)
        }
    }
}
