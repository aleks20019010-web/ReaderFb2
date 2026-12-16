package com.nightread.app.scanner

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Log
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookCache
import com.nightread.app.data.BookDao
import com.nightread.app.data.BookDeduplicationIndex
import com.nightread.app.data.BookDeduplicator
import com.nightread.app.data.BookEntity
import com.nightread.app.scanner.processors.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class LibraryScanner(
    private val context: Context,
    private val bookDao: BookDao
) {
    companion object {
        private const val TAG = "LibraryScanner"
        private const val BATCH_SIZE = 24
        private const val MAX_ZIP_SIZE_MB = 25
        private const val TIMEOUT_PER_BOOK_MS = 15_000L
        private const val MAX_FILES_TO_SCAN = 10000
        private const val SCAN_COOLDOWN_MS = 3000L
        private const val CACHE_CLEANUP_INTERVAL = 7 * 24 * 60 * 60 * 1000L // 7 дней
        private const val MAX_SCAN_DEPTH = 5
        private const val MAX_FILE_SIZE_BYTES = 100L * 1024 * 1024 // 100 MB
        private val PARALLEL_WORKERS: Int
            get() = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)

        @Volatile
        private var INSTANCE: LibraryScanner? = null

        fun getInstance(context: Context, bookDao: BookDao): LibraryScanner {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: LibraryScanner(context.applicationContext, bookDao).also {
                    INSTANCE = it
                }
            }
        }
    }

    // Процессоры
    private val fb2Processor = Fb2Processor()
    private val epubProcessor = EpubProcessor()
    private val fb3Processor = Fb3Processor()
    private val mobiProcessor = MobiProcessor()
    private val zipProcessor = ZipProcessor()

    // Состояние
    private val _isScanning = AtomicBoolean(false)
    val isScanning: Boolean get() = _isScanning.get()

    private var scanJob: Job? = null
    private var lastScanTime = 0L

    // Компоненты
    private val progressManager = ProgressManager()
    private val etaCalculator = EtaCalculator()
    private val memoryMonitor = MemoryMonitor()
    private val scanPrefs = ScannerPreferences(context)

    // Flow для прогресса
    val progress: StateFlow<ScanProgress> = progressManager.progress

    // Корутин скоуп
    private val scannerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Исключаемые папки
    private val excludePaths = setOf(
        "android", "data", "obb", "cache", "system",
        "proc", "sys", "root", ".thumbnails",
        "dcim", "pictures", "movies", "music",
        "notifications", "ringtones", "podcasts",
        "alarms", "audiobooks", "backup", "backups"
    )

    suspend fun checkForNewBooks(silent: Boolean = true): Job {
        return scanBooks(force = false, silent = silent)
    }

    /**
     * Быстрый импорт одного нового файла без сканирования всей библиотеки.
     * Возвращает true, если книга была успешно добавлена.
     */
    suspend fun importSingleFile(file: File): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!file.exists() || !file.isFile || !file.canRead()) return@withContext false
            if (!hasSupportedBookExtension(file.name)) return@withContext false

            val normalizedPath = normalizePathFast(file.absolutePath)
            val db = AppDatabase.getDatabase(context)
            val deletedDao = db.deletedBookDao()
            val deletedPaths = try {
                deletedDao.getAllDeletedPaths().map { normalizePathFast(it) }.toHashSet()
            } catch (_: Throwable) {
                emptySet()
            }
            if (normalizedPath in deletedPaths || file.absolutePath in deletedPaths) {
                return@withContext false
            }

            val existingPaths = try {
                bookDao.getAllBookPaths().map { normalizePathFast(it) }.toHashSet()
            } catch (_: Throwable) {
                emptySet()
            }
            if (normalizedPath in existingPaths || file.absolutePath in existingPaths) {
                return@withContext false
            }

            if (file.name.lowercase().endsWith(".zip") &&
                !file.name.lowercase().endsWith(".fb2.zip") &&
                !file.name.lowercase().endsWith(".fb3.zip")
            ) {
                if (!ZipProcessor.hasSupportedBookInside(file)) return@withContext false
            }

            val result = withTimeoutOrNull(TIMEOUT_PER_BOOK_MS) { processBook(file) }
            if (result is ProcessResult.Success) {
                val deletedSha1s = try {
                    deletedDao.getAllDeletedSha1s().toHashSet()
                } catch (_: Throwable) {
                    emptySet()
                }
                if (result.entity.sha1 in deletedSha1s) {
                    return@withContext false
                }
                val isNew = bookDao.importOrUpdateBookReturningIsNew(result.entity)
                updateCache(listOf(result), listOf(file))
                if (isNew) {
                    Log.d(TAG, "Fast single-file import succeeded: ${result.entity.title}")
                } else {
                    val dupKey = "${normalizePathFast(file.absolutePath)}|${file.length()}|${file.lastModified()}"
                    scanPrefs.addDuplicateSkippedEntries(listOf(dupKey))
                    Log.d(TAG, "Fast single-file import skipped duplicate: ${result.entity.title} (${file.absolutePath})")
                }
                return@withContext isNew
            }
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Error in importSingleFile for ${file.name}", e)
            false
        }
    }

    /**
     * Запуск сканирования:
     * - force = false: быстрое инкрементальное сканирование (только новые книги через MediaStore + целевые папки)
     * - force = true: полное сканирование (включая корень хранилища, очистку и дозагрузку отсутствующих обложек)
     * - silent = true: фоновый режим без показа баннера прогресса, пока не найдены новые книги
     */
    suspend fun scanBooks(force: Boolean = false, silent: Boolean = false): Job {
        if (_isScanning.get()) {
            Log.d(TAG, "Scan already in progress")
            return scanJob ?: CompletableDeferred(Unit)
        }

        if (!force) {
            val now = System.currentTimeMillis()
            if (now - lastScanTime < SCAN_COOLDOWN_MS) {
                Log.d(TAG, "Recent scan, skipping")
                return CompletableDeferred(Unit)
            }
        }

        _isScanning.set(true)
        etaCalculator.reset()

        scanJob = scannerScope.launch {
            try {
                performScan(force = force, silent = silent)
                lastScanTime = System.currentTimeMillis()
                scanPrefs.saveLastScanTime(lastScanTime)
            } catch (e: CancellationException) {
                Log.d(TAG, "Scan cancelled")
                if (!silent) {
                    progressManager.forceUpdate {
                        it.copy(phase = ScanPhase.CANCELLED, overallProgress = 100)
                    }
                }
            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "Out of memory during scan", e)
                System.gc()
                if (!silent) {
                    try {
                        withContext(Dispatchers.Main) {
                            android.widget.Toast.makeText(
                                context,
                                "Недостаточно памяти для сканирования",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    } catch (toastError: Exception) {
                        Log.e(TAG, "Cannot show toast", toastError)
                    }
                    progressManager.forceUpdate {
                        it.copy(
                            phase = ScanPhase.ERROR,
                            overallProgress = 100,
                            currentFile = "Ошибка памяти"
                        )
                    }
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Scan error", e)
                if (!silent) {
                    try {
                        withContext(Dispatchers.Main) {
                            android.widget.Toast.makeText(
                                context,
                                "Ошибка сканирования: ${e.message}",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    } catch (toastError: Exception) {
                        Log.e(TAG, "Cannot show toast", toastError)
                    }
                    progressManager.forceUpdate {
                        it.copy(
                            phase = ScanPhase.ERROR,
                            overallProgress = 100,
                            currentFile = "Ошибка: ${e.message}"
                        )
                    }
                }
            } finally {
                _isScanning.set(false)
                scanJob = null
                if (force) {
                    try {
                        cleanupCache()
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error cleaning cache", e)
                    }
                }
            }
        }

        return scanJob ?: kotlinx.coroutines.CompletableDeferred(Unit)
    }

    private suspend fun performScan(force: Boolean, silent: Boolean) {
        val startTime = System.currentTimeMillis()

        Log.d(TAG, "Starting scan (force=$force, silent=$silent)")

        if (!silent) {
            progressManager.forceUpdate {
                it.copy(
                    phase = ScanPhase.INITIALIZING,
                    overallProgress = 0,
                    currentFile = if (force) "Подготовка полного сканирования..." else "Поиск новых книг..."
                )
            }
        }

        val existingPaths = withContext(Dispatchers.IO) {
            try {
                val raw = bookDao.getAllBookPaths()
                val set = HashSet<String>(raw.size * 2)
                for (p in raw) {
                    set.add(p)
                    set.add(normalizePathFast(p))
                }
                set
            } catch (e: Throwable) {
                Log.e(TAG, "Error getting existing book paths", e)
                HashSet<String>()
            }
        }

        if (force) {
            scanPrefs.clearDuplicateSkippedCache()
        }
        val duplicateSkippedCache = if (force) emptySet<String>() else scanPrefs.getDuplicateSkippedCache()

        val discoveredFiles = scanFilesWithProgress(
            fullScan = force,
            silent = silent,
            existingPaths = existingPaths
        )
        Log.d(TAG, "Discovered ${discoveredFiles.size} candidate files (existing DB paths: ${existingPaths.size / 2})")

        val deletedPathsSet = withContext(Dispatchers.IO) {
            try {
                val rawDeleted = AppDatabase.getDatabase(context).deletedBookDao().getAllDeletedPaths()
                val set = HashSet<String>(rawDeleted.size * 2)
                for (p in rawDeleted) {
                    set.add(p)
                    set.add(normalizePathFast(p))
                }
                set
            } catch (_: Throwable) {
                HashSet<String>()
            }
        }

        val booksToProcess = discoveredFiles.filter { file ->
            val path = file.absolutePath
            val norm = normalizePathFast(path)
            if (path in existingPaths || norm in existingPaths) return@filter false
            if (path in deletedPathsSet || norm in deletedPathsSet) return@filter false
            if (duplicateSkippedCache.isNotEmpty()) {
                val sig = "$norm|${file.length()}|${file.lastModified()}"
                if (sig in duplicateSkippedCache) return@filter false
            }
            true
        }

        if (booksToProcess.isEmpty()) {
            val repairedCovers = if (force) cleanupInvalidEntriesAndBackfillCovers() else 0
            val durationMs = System.currentTimeMillis() - startTime
            Log.d(TAG, "No new books found in ${durationMs}ms (force=$force, repairedCovers=$repairedCovers)")

            if (!silent) {
                val statusText = when {
                    repairedCovers > 0 -> "Обновлено обложек: $repairedCovers"
                    discoveredFiles.isEmpty() -> "Книги не найдены на устройстве"
                    else -> "Новых книг нет (всего: ${discoveredFiles.size})"
                }
                progressManager.forceUpdate {
                    it.copy(
                        phase = ScanPhase.COMPLETED,
                        overallProgress = 100,
                        booksFound = discoveredFiles.size,
                        booksAdded = 0,
                        booksSkipped = discoveredFiles.size,
                        eta = statusText
                    )
                }
            }
            try {
                scanPrefs.saveLastScanCount(0)
            } catch (e: Throwable) {
                Log.e(TAG, "Error saving scan count", e)
            }
            return
        }

        // Even in silent mode, if new books ARE found, show clean progress while importing them
        progressManager.forceUpdate {
            it.copy(
                phase = ScanPhase.PROCESSING_BOOKS,
                overallProgress = 25,
                booksFound = booksToProcess.size,
                booksProcessed = 0,
                booksAdded = 0,
                currentFile = "Добавление новых книг: ${booksToProcess.size}..."
            )
        }

        val addedCount = processBooksInBatches(booksToProcess)
        val repairedCovers = if (force) cleanupInvalidEntriesAndBackfillCovers() else 0

        val duration = ((System.currentTimeMillis() - startTime) / 1000).coerceAtLeast(0)

        try {
            scanPrefs.saveLastScanCount(addedCount)
            scanPrefs.saveLastScanDuration(duration)
        } catch (e: Exception) {
            Log.e(TAG, "Error saving scan stats", e)
        }

        val summaryEta = buildString {
            if (addedCount > 0) {
                append("Добавлено книг: $addedCount")
                if (duration > 0) append(" (${duration}с)")
            } else {
                append("Завершено за ${duration}с")
            }
            if (repairedCovers > 0) append(" • обложек: +$repairedCovers")
        }

        progressManager.forceUpdate {
            it.copy(
                phase = ScanPhase.COMPLETED,
                overallProgress = 100,
                phaseProgress = 100,
                booksAdded = addedCount,
                eta = summaryEta,
                speed = "Готово"
            )
        }

        Log.d(TAG, "Scan completed in ${duration}s. Added: $addedCount, Repaired covers: $repairedCovers")
    }

    /**
     * Fast, silent startup cleanup that removes previously imported .txt files,
     * non-book files (e.g., CMakeLists, README, LICENSE), and .zip archives without e-books.
     */
    suspend fun quickCleanupInvalidEntries(): Int = withContext(Dispatchers.IO) {
        try {
            val allBooks = try { bookDao.getBooksForMaintenance() } catch (_: Throwable) { emptyList() }
            if (allBooks.isEmpty()) return@withContext 0

            val invalidSha1s = mutableListOf<String>()
            for (book in allBooks) {
                if (isInvalidLibraryEntry(book.filePath, book.fileSize, book.title, book.author)) {
                    invalidSha1s.add(book.sha1)
                }
            }

            if (invalidSha1s.isNotEmpty()) {
                invalidSha1s.chunked(200).forEach { chunk ->
                    try {
                        bookDao.deleteBooksBySha1s(chunk)
                    } catch (e: Throwable) {
                        Log.w(TAG, "Failed deleting invalid startup entries", e)
                    }
                }
                Log.d(TAG, "Quick startup cleanup removed ${invalidSha1s.size} invalid entries")
            }
            val mergedDuplicates = deduplicateExistingLibrary()
            invalidSha1s.size + mergedDuplicates
        } catch (e: Throwable) {
            Log.e(TAG, "Error during quickCleanupInvalidEntries", e)
            0
        }
    }

    /**
     * Безопасно объединяет уже существующие дубликаты в Room БД (разные SHA-1 / разные папки,
     * но одинаковые книга + автор / серия+номер / аннотация / размер+имя файла).
     * Физические файлы на устройстве НЕ удаляются; прогресс чтения, избранное и обложки сохраняются.
     */
    suspend fun deduplicateExistingLibrary(): Int = withContext(Dispatchers.IO) {
        try {
            val allBooks = try { bookDao.getAllBooksSync() } catch (_: Throwable) { emptyList() }
            if (allBooks.size < 2) return@withContext 0

            // Сортируем по ценности записи: сначала книги с прогрессом чтения, избранные, с существующим файлом и обложкой
            val prioritized = allBooks.sortedWith(
                compareByDescending<BookEntity> { BookDeduplicator.survivorScore(it) }
                    .thenByDescending { it.lastReadTime }
                    .thenBy { it.dateAdded }
            )

            val index = BookDeduplicationIndex()
            val survivorsToUpdate = LinkedHashMap<String, BookEntity>()
            val duplicateSha1sToDelete = ArrayList<String>()
            val skippedFileSignatures = ArrayList<String>()

            for (book in prioritized) {
                val match = index.findDuplicate(book)
                if (match != null && match.existing.sha1 != book.sha1) {
                    val currentSurvivor = survivorsToUpdate[match.existing.sha1] ?: match.existing
                    val merged = BookDeduplicator.mergeDuplicate(currentSurvivor, book)
                    if (merged != currentSurvivor) {
                        survivorsToUpdate[merged.sha1] = merged
                        index.addOrUpdate(merged)
                    }
                    duplicateSha1sToDelete.add(book.sha1)

                    // Запоминаем путь дубликата, чтобы инкрементальное сканирование не парсило его снова
                    val dupPath = book.filePath
                    if (!dupPath.isNullOrBlank() && dupPath != merged.filePath) {
                        try {
                            val f = File(dupPath)
                            if (f.exists() && f.isFile) {
                                skippedFileSignatures.add("${normalizePathFast(f.absolutePath)}|${f.length()}|${f.lastModified()}")
                            }
                        } catch (_: Throwable) {}
                    }
                    Log.d(
                        TAG,
                        "Deduplicating DB entry (${match.reason}): removing '${book.title}' (${book.sha1}, ${book.filePath}), keeping '${merged.title}' (${merged.sha1}, ${merged.filePath})"
                    )
                } else {
                    index.addOrUpdate(book)
                }
            }

            if (survivorsToUpdate.isNotEmpty() || duplicateSha1sToDelete.isNotEmpty()) {
                try {
                    bookDao.applyDeduplicationBatch(
                        survivorsToUpdate = survivorsToUpdate.values.toList(),
                        duplicateSha1sToDelete = duplicateSha1sToDelete
                    )
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed applying deduplication batch, falling back to individual ops", e)
                    for (updated in survivorsToUpdate.values) {
                        try {
                            bookDao.updateBook(updated)
                        } catch (inner: Throwable) {
                            Log.w(TAG, "Failed updating deduplicated survivor ${updated.sha1}", inner)
                        }
                    }
                    duplicateSha1sToDelete.chunked(200).forEach { chunk ->
                        try {
                            bookDao.deleteBooksBySha1s(chunk)
                        } catch (inner: Throwable) {
                            Log.w(TAG, "Failed deleting duplicate DB entries", inner)
                        }
                    }
                }
            }

            if (duplicateSha1sToDelete.isNotEmpty()) {
                if (skippedFileSignatures.isNotEmpty()) {
                    scanPrefs.addDuplicateSkippedEntries(skippedFileSignatures)
                }
                Log.d(TAG, "Existing library deduplication merged and removed ${duplicateSha1sToDelete.size} duplicate rows")
            }

            duplicateSha1sToDelete.size
        } catch (e: Throwable) {
            Log.e(TAG, "Error during deduplicateExistingLibrary", e)
            0
        }
    }

    private fun isInvalidLibraryEntry(
        path: String?,
        fileSize: Long,
        title: String,
        author: String?
    ): Boolean {
        val lowerPath = path?.lowercase()?.trim() ?: ""
        if (lowerPath.isEmpty()) return false

        // Always reject .txt files
        if (lowerPath.endsWith(".txt")) return true

        // Supported e-book extensions
        val hasSupportedExt = lowerPath.endsWith(".fb2") ||
            lowerPath.endsWith(".epub") ||
            lowerPath.endsWith(".fb3") ||
            lowerPath.endsWith(".mobi") ||
            lowerPath.endsWith(".azw") ||
            lowerPath.endsWith(".azw3") ||
            lowerPath.endsWith(".fbz") ||
            lowerPath.endsWith(".fb2.zip") ||
            lowerPath.endsWith(".fb3.zip")

        if (hasSupportedExt) return false

        if (lowerPath.endsWith(".zip")) {
            val file = File(path!!)
            if (file.exists() && file.canRead()) {
                return !ZipProcessor.hasSupportedBookInside(file)
            }
            // If file is missing or unreadable, still remove obvious previously-imported non-book zips
            val fileName = file.name
            if (!com.nightread.app.data.BookFormatHelper.isCloudBookCandidate(fileName, fileSize)) {
                return true
            }
            if (title.trim().lowercase().endsWith(".zip") && BookDeduplicator.isUnknownAuthor(author)) {
                return true
            }
            return false
        }

        // Any other file extension (e.g., CMakeLists.txt, README.md, LICENSE, .xml, .json, extensionless junk)
        return true
    }

    /**
     * Cleans up previously imported .txt entries and bookless .zip archives from the DB,
     * and backfills missing or purged covers for existing books using the improved extractors.
     */
    private suspend fun cleanupInvalidEntriesAndBackfillCovers(): Int {
        val repairedCovers = java.util.concurrent.atomic.AtomicInteger(0)
        try {
            deduplicateExistingLibrary()
            val allBooks = withContext(Dispatchers.IO) {
                try { bookDao.getBooksForMaintenance() } catch (_: Throwable) { emptyList() }
            }
            if (allBooks.isEmpty()) return 0

            val checkedNoCover = scanPrefs.getCheckedNoCoverSha1s()
            val invalidSha1s = mutableListOf<String>()
            val booksNeedingCovers = mutableListOf<com.nightread.app.data.BookMaintenanceRow>()

            for (book in allBooks) {
                if (!_isScanning.get()) break
                val path = book.filePath

                if (isInvalidLibraryEntry(book.filePath, book.fileSize, book.title, book.author)) {
                    invalidSha1s.add(book.sha1)
                    continue
                }

                // Skip books already verified to have no embedded cover so they aren't re-parsed on every scan
                if (book.coverPath.isNullOrBlank() && book.sha1 in checkedNoCover) {
                    continue
                }

                val existingCover = book.coverPath
                val needsCover = existingCover.isNullOrBlank() ||
                    existingCover.contains("/cache/") ||
                    try {
                        val cf = File(existingCover)
                        !cf.exists() || cf.length() == 0L
                    } catch (_: Throwable) {
                        true
                    }

                if (needsCover && !path.isNullOrBlank()) {
                    booksNeedingCovers.add(book)
                }
            }

            if (invalidSha1s.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    invalidSha1s.chunked(200).forEach { chunk ->
                        try {
                            bookDao.deleteBooksBySha1s(chunk)
                        } catch (e: Throwable) {
                            Log.w(TAG, "Failed to delete invalid entries", e)
                        }
                    }
                }
                Log.d(TAG, "Cleaned up ${invalidSha1s.size} invalid (.txt / bookless .zip) entries")
            }

            if (booksNeedingCovers.isNotEmpty()) {
                val totalToFix = booksNeedingCovers.size
                val processedCovers = java.util.concurrent.atomic.AtomicInteger(0)
                val newlyConfirmedNoCover = java.util.Collections.synchronizedList(mutableListOf<String>())
                val coverSemaphore = kotlinx.coroutines.sync.Semaphore(PARALLEL_WORKERS.coerceAtMost(4))

                coroutineScope {
                    booksNeedingCovers.map { book ->
                        async(Dispatchers.IO) {
                            coverSemaphore.acquire()
                            try {
                                if (!_isScanning.get()) return@async
                                currentCoroutineContext().ensureActive()

                                val path = book.filePath ?: return@async
                                val file = File(path)
                                if (!file.exists() || !file.canRead()) return@async

                                val newCoverPath = withTimeoutOrNull(8_000L) {
                                    BookCoverBackfillHelper.extractCoverForFile(file, book.sha1, context)
                                }
                                if (!newCoverPath.isNullOrBlank()) {
                                    try {
                                        bookDao.updateCoverPath(book.sha1, newCoverPath)
                                        repairedCovers.incrementAndGet()
                                    } catch (e: Throwable) {
                                        Log.w(TAG, "Failed updating coverPath for ${book.sha1}", e)
                                    }
                                } else {
                                    newlyConfirmedNoCover.add(book.sha1)
                                }

                                val done = processedCovers.incrementAndGet()
                                if (done % 5 == 0 || done == totalToFix) {
                                    progressManager.update {
                                        it.copy(
                                            phase = ScanPhase.PROCESSING_BOOKS,
                                            overallProgress = 90 + ((done.toFloat() / totalToFix) * 9).toInt().coerceAtMost(9),
                                            currentFile = "Поиск обложек: $done/$totalToFix"
                                        )
                                    }
                                }
                            } finally {
                                coverSemaphore.release()
                            }
                        }
                    }.awaitAll()
                }

                if (newlyConfirmedNoCover.isNotEmpty()) {
                    scanPrefs.markCheckedNoCover(newlyConfirmedNoCover)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Error during cleanup/cover backfill", e)
        }
        return repairedCovers.get()
    }

    private fun normalizePathFast(path: String): String {
        return if (path.startsWith("/sdcard/")) {
            "/storage/emulated/0/" + path.removePrefix("/sdcard/")
        } else {
            path
        }
    }

    private fun hasSupportedBookExtension(fileName: String): Boolean {
        val dotIdx = fileName.lastIndexOf('.')
        if (dotIdx <= 0 || dotIdx == fileName.length - 1) return false
        val ext = fileName.substring(dotIdx + 1).lowercase()
        return ext == "fb2" || ext == "epub" || ext == "fb3" ||
            ext == "mobi" || ext == "azw" || ext == "azw3" ||
            ext == "fbz" || ext == "zip"
    }

    private suspend fun scanFilesWithProgress(
        fullScan: Boolean,
        silent: Boolean,
        existingPaths: Set<String>
    ): List<File> {
        val foundByPath = LinkedHashMap<String, File>()
        val nonBookZipCache = scanPrefs.getNonBookZipCache()
        var nonBookZipCacheDirty = false

        if (!silent) {
            progressManager.forceUpdate {
                it.copy(phase = ScanPhase.SCANNING_FILES, overallProgress = 5, currentFile = "Быстрый поиск книг...")
            }
        }

        // Step 1: Ultra-fast MediaStore query across entire device (~50-150ms)
        val mediaStoreCandidates = queryMediaStoreBookFiles()
        for (file in mediaStoreCandidates) {
            if (!_isScanning.get()) throw CancellationException()
            if (foundByPath.size >= MAX_FILES_TO_SCAN) break
            val normPath = normalizePathFast(file.absolutePath)
            if (foundByPath.containsKey(normPath)) continue

            // Already indexed in DB: include in total count without any stat/zip checks
            if (normPath in existingPaths || file.absolutePath in existingPaths) {
                foundByPath[normPath] = file
                continue
            }

            if (isValidBookCandidate(file, nonBookZipCache) { nonBookZipCacheDirty = true }) {
                foundByPath[normPath] = file
            }
        }

        // Step 2: Fast targeted directory scan (catches newly downloaded files not yet indexed by MediaStore,
        // app-internal folders, Telegram, custom Yandex download folder, and root on fullScan)
        val rootDirs = getScanDirectories(includeRootStorage = fullScan)
        Log.d(TAG, "MediaStore found ${foundByPath.size} files; scanning ${rootDirs.size} directories (fullScan=$fullScan)")

        val visitedDirs = HashSet<String>()
        for ((index, rootDir) in rootDirs.withIndex()) {
            if (!_isScanning.get()) throw CancellationException()
            if (foundByPath.size >= MAX_FILES_TO_SCAN) {
                Log.w(TAG, "Reached max files limit: $MAX_FILES_TO_SCAN")
                break
            }

            if (!rootDir.exists() || !rootDir.canRead()) continue

            if (!silent) {
                val scanProgress = 5 + ((index.toFloat() / rootDirs.size.coerceAtLeast(1)) * 15).toInt()
                progressManager.update {
                    it.copy(
                        phaseProgress = scanProgress,
                        currentFile = "Поиск: ${rootDir.name} (найдено: ${foundByPath.size})"
                    )
                }
            }

            try {
                scanDirectory(
                    directory = rootDir,
                    foundByPath = foundByPath,
                    existingPaths = existingPaths,
                    nonBookZipCache = nonBookZipCache,
                    onZipCacheDirty = { nonBookZipCacheDirty = true },
                    depth = 0,
                    visitedPaths = visitedDirs
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                Log.e(TAG, "Security exception scanning: ${rootDir.absolutePath}", e)
            } catch (e: Throwable) {
                Log.e(TAG, "Error scanning: ${rootDir.absolutePath}", e)
            }
        }

        if (nonBookZipCacheDirty) {
            scanPrefs.saveNonBookZipCache(nonBookZipCache)
        }

        val uniqueFiles = foundByPath.values.toList()
        Log.d(TAG, "Found ${uniqueFiles.size} unique book files")

        if (!silent) {
            progressManager.forceUpdate {
                it.copy(
                    phase = ScanPhase.SCANNING_FILES,
                    phaseProgress = 100,
                    overallProgress = 20,
                    booksFound = uniqueFiles.size,
                    currentFile = "Найдено книг: ${uniqueFiles.size}",
                    memoryUsed = memoryMonitor.getMemoryStatus()
                )
            }
        }

        return uniqueFiles
    }

    private fun queryMediaStoreBookFiles(): List<File> {
        val results = ArrayList<File>()
        try {
            val uri = android.provider.MediaStore.Files.getContentUri("external")
            val projection = arrayOf(android.provider.MediaStore.Files.FileColumns.DATA)
            val col = android.provider.MediaStore.Files.FileColumns.DATA
            val selection = "$col LIKE '%.fb2' OR $col LIKE '%.epub' OR $col LIKE '%.fb3' OR " +
                "$col LIKE '%.mobi' OR $col LIKE '%.azw' OR $col LIKE '%.azw3' OR " +
                "$col LIKE '%.fbz' OR $col LIKE '%.zip'"
            context.contentResolver.query(uri, projection, selection, null, null)?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(col)
                if (dataIdx >= 0) {
                    while (cursor.moveToNext() && results.size < MAX_FILES_TO_SCAN) {
                        val path = cursor.getString(dataIdx) ?: continue
                        if (path.isBlank()) continue
                        val lower = path.lowercase()
                        if (lower.contains("/android/data/") || lower.contains("/android/obb/") || lower.contains("/.thumbnails/")) {
                            continue
                        }
                        if (!hasSupportedBookExtension(path)) continue
                        val file = File(path)
                        if (file.exists()) {
                            results.add(file)
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "MediaStore query failed, falling back to directory scan: ${e.message}")
        }
        return results
    }

    private fun scanDirectory(
        directory: File,
        foundByPath: LinkedHashMap<String, File>,
        existingPaths: Set<String>,
        nonBookZipCache: MutableSet<String>,
        onZipCacheDirty: () -> Unit,
        depth: Int = 0,
        visitedPaths: MutableSet<String> = mutableSetOf()
    ) {
        if (!_isScanning.get() || foundByPath.size >= MAX_FILES_TO_SCAN || depth > MAX_SCAN_DEPTH) return

        try {
            val canonicalPath = try {
                directory.canonicalPath
            } catch (e: Throwable) {
                directory.absolutePath
            }

            if (!visitedPaths.add(canonicalPath)) return
            if (!directory.exists() || !directory.isDirectory || !directory.canRead()) return

            val entries = try {
                directory.listFiles()
            } catch (_: Throwable) {
                null
            } ?: return

            for (entry in entries) {
                if (!_isScanning.get() || foundByPath.size >= MAX_FILES_TO_SCAN) break

                try {
                    val name = entry.name
                    if (name.startsWith(".")) continue

                    // Fast string extension check BEFORE expensive FUSE isFile/length/canRead syscalls
                    if (hasSupportedBookExtension(name)) {
                        val normPath = normalizePathFast(entry.absolutePath)
                        if (!foundByPath.containsKey(normPath)) {
                            if (normPath in existingPaths || entry.absolutePath in existingPaths) {
                                foundByPath[normPath] = entry
                            } else if (isValidBookCandidate(entry, nonBookZipCache, onZipCacheDirty)) {
                                foundByPath[normPath] = entry
                            }
                        }
                        continue
                    }

                    // Skip obvious non-directory files (names with common non-book extensions) without FUSE stat
                    val dotIdx = name.lastIndexOf('.')
                    if (dotIdx > 0 && dotIdx < name.length - 1) {
                        val ext = name.substring(dotIdx + 1).lowercase()
                        if (ext in SKIP_FILE_EXTENSIONS) continue
                    }

                    if (entry.isDirectory) {
                        val dirLower = name.lowercase()
                        if (!excludePaths.contains(dirLower)) {
                            scanDirectory(entry, foundByPath, existingPaths, nonBookZipCache, onZipCacheDirty, depth + 1, visitedPaths)
                        }
                    }
                } catch (_: Throwable) {
                    // skip problematic entries
                }
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Security exception: ${directory.absolutePath}", e)
        } catch (e: StackOverflowError) {
            Log.e(TAG, "Stack overflow: ${directory.absolutePath}", e)
        } catch (e: Throwable) {
            Log.e(TAG, "Error scanning: ${directory.absolutePath}", e)
        }
    }

    private val SKIP_FILE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "svg",
        "mp4", "mkv", "avi", "mov", "webm", "3gp",
        "mp3", "m4a", "wav", "ogg", "flac", "aac", "opus",
        "apk", "xapk", "obb", "so", "dex", "odex",
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "txt", "log", "json", "xml", "html", "htm", "css", "js", "db", "db-wal", "db-shm",
        "nomedia", "tmp", "bak", "part", "crdownload"
    )

    private fun isValidBookCandidate(
        file: File,
        nonBookZipCache: MutableSet<String>,
        onZipCacheDirty: () -> Unit
    ): Boolean {
        return try {
            val name = file.name.lowercase()
            val dotIdx = name.lastIndexOf('.')
            if (dotIdx <= 0 || dotIdx == name.length - 1) return false
            val extension = name.substring(dotIdx + 1)

            when (extension) {
                "fb2", "epub", "fb3", "mobi", "azw", "azw3", "fbz" -> {
                    if (!file.isFile || !file.canRead()) return false
                    val len = file.length()
                    len > 0L && len <= MAX_FILE_SIZE_BYTES
                }
                "zip" -> {
                    if (!file.isFile || !file.canRead()) return false
                    val len = file.length()
                    if (len <= 0L || len > MAX_FILE_SIZE_BYTES) return false
                    if (name.endsWith(".fb2.zip") || name.endsWith(".fb3.zip")) return true

                    val cacheKey = "${file.absolutePath}|$len|${file.lastModified()}"
                    if (cacheKey in nonBookZipCache) return false

                    val hasBook = ZipProcessor.hasSupportedBookInside(file)
                    if (!hasBook) {
                        nonBookZipCache.add(cacheKey)
                        onZipCacheDirty()
                    }
                    hasBook
                }
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun getScanDirectories(includeRootStorage: Boolean): List<File> {
        val dirs = mutableListOf<File>()
        val seenPaths = mutableSetOf<String>()

        fun addDirectory(dir: File) {
            try {
                if (!dir.exists() || !dir.isDirectory) return
                val canonicalPath = dir.canonicalPath
                if (seenPaths.add(canonicalPath)) {
                    val isAccessible = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        dir.canRead() &&
                            !dir.absolutePath.contains("/Android/data") &&
                            !dir.absolutePath.contains("/Android/obb")
                    } else {
                        dir.canRead()
                    }
                    if (isAccessible) {
                        dirs.add(dir)
                    }
                }
            } catch (_: Exception) {
                // skip
            }
        }

        try {
            val externalStorage = Environment.getExternalStorageDirectory()

            // Priority book/download folders first (scanned in both incremental & full scans)
            val bookDirs = listOf(
                "Books", "books", "Книги", "книги",
                "Download", "Downloads", "Загрузки",
                "Documents", "Документы",
                "Ebooks", "eBooks", "Library", "library",
                "FB2", "EPUB", "MOBI", "FictionBook",
                "Read", "Reading", "Чтение",
                "Telegram", "Telegram/Telegram Documents",
                "Download/Telegram"
            )
            for (dirName in bookDirs) {
                addDirectory(File(externalStorage, dirName))
            }

            // Custom sync download folder if configured
            try {
                val customUriStr = com.nightread.app.data.SyncSettingsManager.getDownloadFolderUri(context)
                if (customUriStr != null) {
                    val resolved = com.nightread.app.data.SyncSettingsManager.resolveUriToPath(context, Uri.parse(customUriStr))
                    if (resolved != null) addDirectory(File(resolved))
                }
            } catch (_: Throwable) {}

            // Only walk the entire storage root during explicit full scans
            if (includeRootStorage) {
                addDirectory(externalStorage)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error getting external storage", e)
        }

        try {
            val appDirs = context.getExternalFilesDirs(null)
            for (dir in appDirs) {
                if (dir != null) addDirectory(dir)
            }

            if (context.filesDir != null) {
                addDirectory(File(context.filesDir, "books"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error getting app directories", e)
        }

        return dirs
    }

    private suspend fun processBooksInBatches(books: List<File>): Int {
        val totalBooks = books.size
        var processedCount = 0
        var addedCount = 0
        var skippedCount = 0

        val sortedBooks = books.sortedBy { it.length() }
        val deletedDao = AppDatabase.getDatabase(context).deletedBookDao()
        val deletedSha1s = withContext(Dispatchers.IO) {
            try { deletedDao.getAllDeletedSha1s().toHashSet() } catch (_: Throwable) { emptySet() }
        }
        val deletedPaths = withContext(Dispatchers.IO) {
            try {
                deletedDao.getAllDeletedPaths().map { normalizePathFast(it) }.toHashSet()
            } catch (_: Throwable) {
                emptySet()
            }
        }

        sortedBooks.chunked(BATCH_SIZE).forEachIndexed { _, batch ->
            if (!_isScanning.get()) {
                throw CancellationException()
            }

            val batchResults = processBookBatch(batch)
            val fileByPath = batch.associateBy { it.absolutePath }
            val allParsedEntities = batchResults.mapNotNull { it.entity }
            val entities = allParsedEntities.filter { entity ->
                val normPath = entity.filePath?.let { normalizePathFast(it) }
                entity.sha1 !in deletedSha1s && (normPath == null || normPath !in deletedPaths)
            }
            skippedCount += (batch.size - entities.size)

            if (entities.isNotEmpty()) {
                try {
                    val importResult = bookDao.importOrUpdateBooksWithResult(entities)
                    addedCount += importResult.addedCount
                    skippedCount += (entities.size - importResult.addedCount).coerceAtLeast(0)

                    if (importResult.duplicateFilePaths.isNotEmpty()) {
                        val dupSignatures = importResult.duplicateFilePaths.mapNotNull { path ->
                            val f = fileByPath[path] ?: File(path)
                            if (f.exists() && f.isFile) {
                                "${normalizePathFast(f.absolutePath)}|${f.length()}|${f.lastModified()}"
                            } else {
                                null
                            }
                        }
                        if (dupSignatures.isNotEmpty()) {
                            scanPrefs.addDuplicateSkippedEntries(dupSignatures)
                        }
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Batch importOrUpdateBooksWithResult failed, falling back per book: ${e.message}")
                    val dupSignatures = mutableListOf<String>()
                    for (entity in entities) {
                        try {
                            val isNew = bookDao.importOrUpdateBookReturningIsNew(entity)
                            if (isNew) {
                                addedCount++
                            } else {
                                skippedCount++
                                entity.filePath?.let { path ->
                                    val f = fileByPath[path] ?: File(path)
                                    if (f.exists() && f.isFile) {
                                        dupSignatures.add("${normalizePathFast(f.absolutePath)}|${f.length()}|${f.lastModified()}")
                                    }
                                }
                            }
                        } catch (e2: Throwable) {
                            Log.e(TAG, "Failed to import: ${entity.title}", e2)
                            skippedCount++
                        }
                    }
                    if (dupSignatures.isNotEmpty()) {
                        scanPrefs.addDuplicateSkippedEntries(dupSignatures)
                    }
                }

                try {
                    updateCache(batchResults, batch)
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to update cache", e)
                }
            }

            processedCount += batch.size

            val overallProgress = 25 + ((processedCount.toFloat() / totalBooks) * 70).toInt()

            progressManager.update { current ->
                current.copy(
                    phase = ScanPhase.PROCESSING_BOOKS,
                    phaseProgress = ((processedCount.toFloat() / totalBooks) * 100).toInt(),
                    overallProgress = overallProgress,
                    booksFound = totalBooks,
                    booksProcessed = processedCount,
                    booksAdded = addedCount,
                    booksSkipped = skippedCount,
                    currentFile = batch.lastOrNull()?.name ?: "",
                    eta = etaCalculator.calculate(processedCount, totalBooks),
                    speed = etaCalculator.getSpeed(),
                    memoryUsed = memoryMonitor.getMemoryStatus()
                )
            }

            if (memoryMonitor.isMemoryLow()) {
                delay(300)
                System.gc()
            }
        }

        return addedCount
    }

    private suspend fun processBookBatch(batch: List<File>): List<ProcessResult> {
        return coroutineScope {
            val semaphore = kotlinx.coroutines.sync.Semaphore(PARALLEL_WORKERS)
            batch.map { file ->
                async(Dispatchers.IO) {
                    semaphore.acquire()
                    try {
                        if (!_isScanning.get()) return@async ProcessResult.Skipped
                        currentCoroutineContext().ensureActive()
                        val result = withTimeoutOrNull(TIMEOUT_PER_BOOK_MS) {
                            processBook(file)
                        }
                        result ?: ProcessResult.Skipped
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error processing ${file.name}", e)
                        ProcessResult.Error(null, Exception(e))
                    } finally {
                        semaphore.release()
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun processSingleFile(file: File): BookEntity? {
        val result = processBook(file)
        return if (result is ProcessResult.Success) result.entity else null
    }

    private suspend fun processBook(file: File): ProcessResult {
        return try {
            if (!file.exists() || !file.canRead()) {
                return ProcessResult.Skipped
            }

            val fileSize = file.length()
            if (fileSize <= 0 || fileSize > MAX_FILE_SIZE_BYTES) {
                return ProcessResult.Skipped
            }

            if (file.name.lowercase().endsWith(".zip")) {
                val sizeMB = fileSize / (1024 * 1024)
                if (sizeMB > MAX_ZIP_SIZE_MB) {
                    return ProcessResult.Skipped
                }
            }

            val processor = getProcessorForFile(file) ?: return ProcessResult.Skipped

            val bookSource = BookSource(
                uri = Uri.fromFile(file),
                name = file.name,
                size = fileSize,
                modified = file.lastModified(),
                realPath = file.absolutePath
            )

            val entity = processor.process(bookSource, context)
            if (entity != null) {
                ProcessResult.Success(entity)
            } else {
                ProcessResult.Skipped
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.e(TAG, "Security exception: ${file.name}", e)
            ProcessResult.Error(exception = e)
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM: ${file.name}", e)
            System.gc()
            ProcessResult.Error(exception = Exception(e))
        } catch (e: Throwable) {
            Log.e(TAG, "Error: ${file.name}", e)
            ProcessResult.Error(exception = if (e is Exception) e else Exception(e))
        }
    }

    private fun getProcessorForFile(file: File): BookProcessor? {
        val name = file.name.lowercase()
        when {
            name.endsWith(".txt") -> return null
            name.endsWith(".fb2.zip") || name.endsWith(".fbz") -> return zipProcessor
            name.endsWith(".fb2") -> return fb2Processor
            name.endsWith(".epub") -> return epubProcessor
            name.endsWith(".fb3") || name.endsWith(".fb3.zip") -> return fb3Processor
            name.endsWith(".mobi") || name.endsWith(".azw") || name.endsWith(".azw3") -> return mobiProcessor
            name.endsWith(".zip") -> return if (ZipProcessor.hasSupportedBookInside(file)) zipProcessor else null
        }

        return try {
            val headerBytes = ByteArray(1024)
            val readCount = file.inputStream().use { it.read(headerBytes) }
            if (readCount > 0) {
                val headerStr = String(headerBytes, 0, readCount, Charsets.UTF_8).lowercase()
                when {
                    headerStr.contains("<fictionbook") -> fb2Processor
                    headerBytes[0] == 'P'.code.toByte() && headerBytes[1] == 'K'.code.toByte() -> {
                        if (ZipProcessor.hasSupportedBookInside(file)) zipProcessor else null
                    }
                    headerStr.contains("bookmobi") -> mobiProcessor
                    else -> null
                }
            } else {
                null
            }
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "Out-of-memory while probing file ${file.name}", e)
            null
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun updateCache(results: List<ProcessResult>, files: List<File>) {
        try {
            val cacheList = results.zip(files).mapNotNull { (result, file) ->
                val entity = result.entity ?: return@mapNotNull null
                BookCache(
                    path = file.absolutePath,
                    fingerprint = entity.sha1,
                    textHash = null,
                    author = entity.author ?: "Неизвестен",
                    title = entity.title,
                    fileSize = file.length(),
                    lastScanned = System.currentTimeMillis(),
                    format = file.extension.lowercase()
                )
            }

            if (cacheList.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    try {
                        val db = AppDatabase.getDatabase(context)
                        db.bookCacheDao().insertAll(cacheList)
                    } catch (e: Exception) {
                        Log.e(TAG, "DB insert cache failed", e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update cache", e)
        }
    }

    fun cancelScanning() {
        _isScanning.set(false)
        scanJob?.cancel()
        scanJob = null
    }

    private suspend fun cleanupCache() {
        try {
            withContext(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(context)
                val oldCache = db.bookCacheDao().getAll().filter {
                    System.currentTimeMillis() - it.lastScanned > CACHE_CLEANUP_INTERVAL
                }

                if (oldCache.isNotEmpty()) {
                    val paths = oldCache.map { it.path }
                    paths.chunked(500).forEach { chunk ->
                        db.bookCacheDao().deleteByPaths(chunk)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Cache cleanup failed", e)
        }
    }

    fun getState(): ScannerState {
        return progress.value.toScannerState()
    }

    suspend fun needsScan(): Boolean {
        if (_isScanning.get()) return false

        val now = System.currentTimeMillis()
        if (now - lastScanTime < SCAN_COOLDOWN_MS) return false

        return try {
            val currentHash = scanPrefs.calculateMediaStoreHash()
            scanPrefs.isLibraryChanged(currentHash)
        } catch (e: Exception) {
            Log.e(TAG, "Error in needsScan", e)
            true
        }
    }

    sealed interface ProcessResult {
        val entity: BookEntity?

        data class Success(override val entity: BookEntity) : ProcessResult
        data object Skipped : ProcessResult {
            override val entity: BookEntity? = null
        }
        data class Error(override val entity: BookEntity? = null, val exception: Exception? = null) : ProcessResult
    }
}
