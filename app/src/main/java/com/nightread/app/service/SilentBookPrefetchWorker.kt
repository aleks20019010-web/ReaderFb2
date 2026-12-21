package com.nightread.app.service

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nightread.app.data.AppDatabase
import com.nightread.app.data.BookDeduplicator
import com.nightread.app.data.BookEntity
import com.nightread.app.data.BookRecommendationEngine
import com.nightread.app.data.KaraDavSyncBackend
import com.nightread.app.data.RecommendationSignalStore
import com.nightread.app.data.SeriesTrackingStore
import com.nightread.app.data.SyncBackend
import com.nightread.app.data.YandexSyncBackend
import com.nightread.app.data.opds.OpdsAcquisition
import com.nightread.app.data.opds.OpdsCatalogStore
import com.nightread.app.data.opds.OpdsEntry
import com.nightread.app.data.opds.OpdsRepository
import com.nightread.app.scanner.LibraryScanner
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Тихий фоновый работник рекомендательного движка:
 * без вопросов, диалогов и уведомлений:
 * 1) заранее подкачивает следующий том серии из облака (Яндекс Диск / KaraDAV) или OPDS,
 *    когда книга прочитана на >= 80%;
 * 2) молча докладывает 1–2 подходящие по вкусу книги из подключённых OPDS-каталогов по Wi-Fi.
 */
class SilentBookPrefetchWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val appContext = context.applicationContext
        val seriesOnly = inputData.getBoolean(KEY_SERIES_ONLY, false)

        return try {
            if (appContext.filesDir.usableSpace < MIN_FREE_BYTES) {
                Log.d(TAG, "Skipping silent prefetch: low free storage")
                return Result.success()
            }

            val db = AppDatabase.getDatabase(appContext)
            val bookDao = db.bookDao()
            val allBooks = bookDao.getAllBooksSync().toMutableList()
            if (allBooks.isEmpty()) return Result.success()

            val deletedSha1s = runCatching { db.deletedBookDao().getAllDeletedSha1s().toHashSet() }
                .getOrElse { emptySet() }
            val deletedPaths = runCatching { db.deletedBookDao().getAllDeletedPaths().toHashSet() }
                .getOrElse { emptySet() }

            var downloadedCount = 0

            // 1. Заранее подкачиваем следующий том начатых/дочитываемых серий (из облака и OPDS)
            val seriesTargets = BookRecommendationEngine.findMissingNextSeriesTargets(allBooks)
            for (target in seriesTargets.take(2)) {
                if (downloadedCount >= MAX_BOOKS_PER_RUN) break

                val importedFromCloud = tryPrefetchSeriesFromCloud(
                    appContext = appContext,
                    db = db,
                    existingBooks = allBooks,
                    deletedSha1s = deletedSha1s,
                    deletedPaths = deletedPaths,
                    target = target
                )
                if (importedFromCloud != null) {
                    allBooks.add(importedFromCloud)
                    downloadedCount++
                    continue
                }

                val importedFromOpds = tryPrefetchSeriesFromOpds(
                    appContext = appContext,
                    existingBooks = allBooks,
                    target = target
                )
                if (importedFromOpds != null) {
                    allBooks.add(importedFromOpds)
                    downloadedCount++
                }
            }

            // 2. Тихое пополнение библиотеки и «Рекомендовано» из OPDS по профилю вкуса
            if (!seriesOnly && downloadedCount < MAX_BOOKS_PER_RUN) {
                val notes = runCatching { db.noteDao().getAllNotesSync() }.getOrElse { emptyList() }
                val notesCountMap = HashMap<String, Int>()
                for (note in notes) {
                    notesCountMap[note.bookId] = (notesCountMap[note.bookId] ?: 0) + 1
                }
                val signals = RecommendationSignalStore.getSnapshot(appContext)
                val profile = BookRecommendationEngine.buildTasteProfile(
                    allBooks = allBooks,
                    notesCountByBookId = notesCountMap,
                    signals = signals
                )

                if (profile.hasStrongAnchors) {
                    val remainingQuota = (MAX_BOOKS_PER_RUN - downloadedCount).coerceAtLeast(0)
                    prefetchOpdsByTaste(
                        appContext = appContext,
                        existingBooks = allBooks,
                        profile = profile,
                        limit = remainingQuota
                    )
                }
            }

            Result.success()
        } catch (t: Throwable) {
            Log.w(TAG, "Silent prefetch failed softly", t)
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }

    private suspend fun tryPrefetchSeriesFromCloud(
        appContext: Context,
        db: AppDatabase,
        existingBooks: List<BookEntity>,
        deletedSha1s: Set<String>,
        deletedPaths: Set<String>,
        target: BookRecommendationEngine.SeriesContinuationTarget
    ): BookEntity? {
        val backends: List<SyncBackend> = listOf(
            YandexSyncBackend(appContext),
            KaraDavSyncBackend(appContext)
        )
        val normSeries = target.seriesName.lowercase(Locale.ROOT).replace('ё', 'е')
        val nextNum = target.nextSeriesIndex

        for (backend in backends) {
            if (!backend.isConfigured(appContext) || !backend.hasNetworkConnection(appContext)) continue
            val rootFolder = runCatching { backend.resolveSyncFolder(appContext) }.getOrNull() ?: continue
            val remoteFiles = collectRemoteBookFiles(backend, appContext, rootFolder)
            if (remoteFiles.isEmpty()) continue

            val candidateRemote = remoteFiles.firstOrNull { item ->
                if (item.path in deletedPaths) return@firstOrNull false
                if (!item.sha1.isNullOrBlank() && item.sha1 in deletedSha1s) return@firstOrNull false
                if (existingBooks.any { existing ->
                        existing.filePath?.endsWith("/${item.name}", ignoreCase = true) == true
                    }
                ) {
                    return@firstOrNull false
                }
                val lowerName = item.name.lowercase(Locale.ROOT).replace('ё', 'е')
                val matchesSeries = lowerName.contains(normSeries)
                val matchesNextNum = nextNum == null || containsVolumeNumber(lowerName, nextNum)
                matchesSeries && matchesNextNum
            } ?: continue

            val ext = resolveExtensionFromName(candidateRemote.name)
            var tempFile: File? = null
            try {
                tempFile = File.createTempFile("cloud_prefetch_", ".$ext", appContext.cacheDir)
                val ok = backend.downloadFile(appContext, candidateRemote.path, tempFile)
                if (!ok || !tempFile.exists() || tempFile.length() <= 0L) {
                    tempFile.delete()
                    continue
                }

                val bookDao = db.bookDao()
                val scanner = LibraryScanner.getInstance(appContext, bookDao)
                val parsed = scanner.processSingleFile(tempFile) ?: run {
                    tempFile.delete()
                    continue
                }
                if (parsed.sha1 in deletedSha1s || BookDeduplicator.findDuplicate(parsed, existingBooks) != null) {
                    tempFile.delete()
                    continue
                }

                val booksDir = File(appContext.filesDir, "books").apply { if (!exists()) mkdirs() }
                val permFile = File(booksDir, "${parsed.sha1}.$ext")
                try {
                    tempFile.copyTo(permFile, overwrite = true)
                    tempFile.delete()
                } catch (_: Throwable) {
                    tempFile.renameTo(permFile)
                }
                tempFile = null

                val finalBook = parsed.copy(
                    filePath = permFile.absolutePath,
                    series = parsed.series ?: target.seriesName,
                    seriesIndex = parsed.seriesIndex ?: target.nextSeriesIndex,
                    isNew = true
                )
                bookDao.importOrUpdateBookReturningIsNew(finalBook)
                Log.d(TAG, "Silently prefetched next series volume from ${backend.displayName}: ${finalBook.title}")
                return finalBook
            } catch (_: Throwable) {
                runCatching { tempFile?.delete() }
            }
        }
        return null
    }

    private suspend fun tryPrefetchSeriesFromOpds(
        appContext: Context,
        existingBooks: List<BookEntity>,
        target: BookRecommendationEngine.SeriesContinuationTarget
    ): BookEntity? {
        val catalogs = OpdsCatalogStore.getCatalogs(appContext)
        val query = buildString {
            append(target.seriesName)
            target.nextSeriesIndex?.let { append(' ').append(it) }
        }.trim()

        for (catalog in catalogs.take(3)) {
            val rootFeed = runCatching { OpdsRepository.fetchFeed(catalog, catalog.url) }.getOrNull() ?: continue
            val searchUrl = rootFeed.searchTemplateUrl ?: continue
            val searchFeed = runCatching { OpdsRepository.searchFeed(catalog, searchUrl, query) }.getOrNull()
                ?: continue

            val match = searchFeed.entries.firstOrNull { entry ->
                entry.isBookEntry &&
                    !wasAttemptedRecently(appContext, entry.id) &&
                    !isAlreadyInLibrary(entry, existingBooks) &&
                    entryMatchesSeriesTarget(entry, target)
            } ?: continue

            markAttempted(appContext, match.id)
            val acq = pickPreferredAcquisition(match) ?: continue
            val res = OpdsRepository.downloadAndImportBook(
                context = appContext,
                catalog = catalog,
                entry = match,
                acquisition = acq,
                skipIfDeleted = true,
                markAsNew = true
            )
            if (res.success && !res.alreadyInLibrary && res.book != null) {
                Log.d(TAG, "Silently prefetched next series volume from OPDS: ${res.book.title}")
                return res.book
            }
        }
        return null
    }

    private suspend fun prefetchOpdsByTaste(
        appContext: Context,
        existingBooks: MutableList<BookEntity>,
        profile: BookRecommendationEngine.TasteProfile,
        limit: Int
    ) {
        if (limit <= 0) return
        val catalogs = OpdsCatalogStore.getCatalogs(appContext)
        if (catalogs.isEmpty()) return

        val topAuthors = BookRecommendationEngine.topPreferredAuthors(existingBooks, limit = 2)
        val scoredEntries = ArrayList<Triple<Float, com.nightread.app.data.opds.OpdsCatalog, OpdsEntry>>()

        for (catalog in catalogs.take(3)) {
            val rootFeed = runCatching { OpdsRepository.fetchFeed(catalog, catalog.url) }.getOrNull() ?: continue

            val candidateEntries = LinkedHashMap<String, OpdsEntry>()
            rootFeed.entries.filter { it.isBookEntry }.forEach { candidateEntries[it.id] = it }

            val searchTemplate = rootFeed.searchTemplateUrl
            if (!searchTemplate.isNullOrBlank()) {
                for (authorQuery in topAuthors) {
                    val resFeed = runCatching { OpdsRepository.searchFeed(catalog, searchTemplate, authorQuery) }.getOrNull()
                    resFeed?.entries?.filter { it.isBookEntry }?.take(12)?.forEach { entry ->
                        candidateEntries.putIfAbsent(entry.id, entry)
                    }
                }
            }

            for (entry in candidateEntries.values) {
                if (wasAttemptedRecently(appContext, entry.id)) continue
                if (isAlreadyInLibrary(entry, existingBooks)) continue
                if (pickPreferredAcquisition(entry) == null) continue

                val score = BookRecommendationEngine.scoreExternalCandidate(
                    profile = profile,
                    title = entry.title,
                    authors = entry.authors,
                    summary = entry.summary
                )
                if (score >= MIN_OPDS_AUTO_SCORE) {
                    scoredEntries.add(Triple(score, catalog, entry))
                }
            }
        }

        val sorted = scoredEntries
            .distinctBy { "${it.third.title.lowercase(Locale.ROOT)}::${it.third.authors.lowercase(Locale.ROOT)}" }
            .sortedByDescending { it.first }

        var imported = 0
        for ((_, catalog, entry) in sorted) {
            if (imported >= limit) break
            markAttempted(appContext, entry.id)
            val acq = pickPreferredAcquisition(entry) ?: continue
            val result = OpdsRepository.downloadAndImportBook(
                context = appContext,
                catalog = catalog,
                entry = entry,
                acquisition = acq,
                skipIfDeleted = true,
                markAsNew = true
            )
            if (result.success && !result.alreadyInLibrary && result.book != null) {
                existingBooks.add(result.book)
                imported++
                Log.d(TAG, "Silently prefetched OPDS pick: ${result.book.title}")
            }
        }
    }

    private suspend fun collectRemoteBookFiles(
        backend: SyncBackend,
        appContext: Context,
        rootFolder: String
    ): List<com.nightread.app.data.ResourceItem> {
        val out = ArrayList<com.nightread.app.data.ResourceItem>()
        val topItems = runCatching { backend.listFiles(appContext, rootFolder) }.getOrElse { emptyList() }
        for (item in topItems) {
            if (item.type == "file" && isSupportedBookFile(item.name)) {
                out.add(item)
            }
        }
        val subFolders = runCatching { backend.listFolders(appContext, rootFolder) }
            .getOrElse { emptyList() }
            .filter { !it.name.equals("Progress", ignoreCase = true) && !it.name.equals("Notes", ignoreCase = true) }
            .take(5)
        for (sub in subFolders) {
            val items = runCatching { backend.listFiles(appContext, sub.path) }.getOrElse { emptyList() }
            for (item in items) {
                if (item.type == "file" && isSupportedBookFile(item.name)) {
                    out.add(item)
                }
            }
        }
        return out
    }

    private fun isSupportedBookFile(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower.endsWith(".fb2") ||
            lower.endsWith(".fb2.zip") ||
            lower.endsWith(".fbz") ||
            lower.endsWith(".fb3") ||
            lower.endsWith(".fb3.zip") ||
            lower.endsWith(".epub") ||
            lower.endsWith(".mobi") ||
            lower.endsWith(".azw3")
    }

    private fun resolveExtensionFromName(name: String): String {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".fb2.zip") -> "fb2.zip"
            lower.endsWith(".fb3.zip") -> "fb3.zip"
            lower.contains('.') -> lower.substringAfterLast('.').ifBlank { "fb2" }
            else -> "fb2"
        }
    }

    private fun containsVolumeNumber(textLower: String, vol: Int): Boolean {
        val regex = Regex("(?<!\\d)0?$vol(?!\\d)")
        return regex.containsMatchIn(textLower)
    }

    private fun entryMatchesSeriesTarget(
        entry: OpdsEntry,
        target: BookRecommendationEngine.SeriesContinuationTarget
    ): Boolean {
        val combined = "${entry.title} ${entry.summary}".lowercase(Locale.ROOT).replace('ё', 'е')
        val seriesLower = target.seriesName.lowercase(Locale.ROOT).replace('ё', 'е')
        val hasSeries = combined.contains(seriesLower)
        val hasAuthor = target.authorHint.isNullOrBlank() ||
            entry.authors.lowercase(Locale.ROOT).replace('ё', 'е')
                .contains(target.authorHint.lowercase(Locale.ROOT).replace('ё', 'е').split(' ').last())
        val hasNextVol = target.nextSeriesIndex == null || containsVolumeNumber(combined, target.nextSeriesIndex)
        return (hasSeries || hasAuthor) && hasNextVol
    }

    private fun isAlreadyInLibrary(entry: OpdsEntry, existingBooks: List<BookEntity>): Boolean {
        val probe = BookEntity(
            sha1 = "opds_probe_${entry.id.hashCode()}",
            title = entry.title,
            author = entry.authors
        )
        return BookDeduplicator.findDuplicate(probe, existingBooks) != null
    }

    private fun pickPreferredAcquisition(entry: OpdsEntry): OpdsAcquisition? {
        val priority = listOf("EPUB", "FB2.ZIP", "FB2", "FB3", "MOBI", "AZW3", "ZIP")
        for (fmt in priority) {
            entry.acquisitions.firstOrNull { it.formatLabel.equals(fmt, ignoreCase = true) }?.let { return it }
        }
        return entry.acquisitions.firstOrNull()
    }

    private fun wasAttemptedRecently(context: Context, entryId: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = PREFIX_ATTEMPTED + entryId.hashCode()
        val ts = prefs.getLong(key, 0L)
        return ts > 0L && (System.currentTimeMillis() - ts) < ATTEMPT_COOLDOWN_MS
    }

    private fun markAttempted(context: Context, entryId: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong(PREFIX_ATTEMPTED + entryId.hashCode(), System.currentTimeMillis()).apply()
    }

    companion object {
        private const val TAG = "SilentPrefetchWorker"
        private const val PERIODIC_WORK_NAME = "SilentBookPrefetchPeriodic"
        private const val SERIES_WORK_NAME = "SilentBookPrefetchNextSeries"
        private const val PREFS_NAME = "silent_prefetch_prefs"
        private const val KEY_SERIES_ONLY = "series_only"
        private const val KEY_LAST_SERIES_TRIGGER_MS = "last_series_trigger_ms"
        private const val PREFIX_ATTEMPTED = "attempted_"

        private const val MAX_BOOKS_PER_RUN = 2
        private const val MIN_OPDS_AUTO_SCORE = 1.85f
        private const val MIN_FREE_BYTES = 50L * 1024L * 1024L
        private val ATTEMPT_COOLDOWN_MS = TimeUnit.DAYS.toMillis(7)
        private val SERIES_TRIGGER_COOLDOWN_MS = TimeUnit.HOURS.toMillis(6)

        fun schedulePeriodic(context: Context) {
            try {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .build()

                val request = PeriodicWorkRequestBuilder<SilentBookPrefetchWorker>(
                    12, TimeUnit.HOURS
                )
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                    .setInputData(workDataOf(KEY_SERIES_ONLY to false))
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to schedule periodic silent prefetch", t)
            }
        }

        fun scheduleNextSeriesVolumePrefetch(context: Context) {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val lastTrigger = prefs.getLong(KEY_LAST_SERIES_TRIGGER_MS, 0L)
            if (now - lastTrigger < SERIES_TRIGGER_COOLDOWN_MS) return

            prefs.edit().putLong(KEY_LAST_SERIES_TRIGGER_MS, now).apply()
            try {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .build()

                val request = OneTimeWorkRequestBuilder<SilentBookPrefetchWorker>()
                    .setConstraints(constraints)
                    .setInitialDelay(10, TimeUnit.SECONDS)
                    .setInputData(workDataOf(KEY_SERIES_ONLY to true))
                    .build()

                WorkManager.getInstance(appCtx).enqueueUniqueWork(
                    SERIES_WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    request
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to enqueue next series prefetch", t)
            }
        }
    }
}
