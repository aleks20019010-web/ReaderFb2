package com.nightread.app.data

import android.content.Context
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File

data class SyncRunStats(
    val uploadedCount: Int = 0,
    val downloadedCount: Int = 0
)

private data class CloudDeletionItem(
    val path: String,
    val cacheKey: String,
    val sha1: String?,
    val fileName: String
)

/**
 * Оркестратор двусторонней синхронизации с облачным/удалённым провайдером (Яндекс Диск или KaraDAV).
 * Отвечает за координацию шагов: прогресс чтения, список файлов, сопоставление SHA-1, скачивание и загрузку книг.
 */
class SyncOrchestrator(
    private val context: Context,
    private val cloudService: CloudFileService,
    private val sha1Extractor: Sha1Extractor,
    private val cacheManager: SyncCacheManager,
    private val progressTracker: SyncProgressTracker,
    private val backend: SyncBackend = YandexSyncBackend(context)
) {
    private val TAG = "SYNC_ORCHESTRATOR"

    var isCancelled: Boolean
        get() = SyncCancellationManager.isCancelled()
        set(value) { SyncCancellationManager.setCancelled(value) }

    private suspend fun checkCancellation() {
        currentCoroutineContext().ensureActive()
        if (SyncCancellationManager.isCancelled()) {
            throw CancellationException("Синхронизация отменена")
        }
    }

    suspend fun sync() {
        SyncCancellationManager.reset()
        syncInternal(finalizeUiState = true, priorUploaded = 0, priorDownloaded = 0)
    }

    suspend fun syncInternal(
        finalizeUiState: Boolean = true,
        priorUploaded: Int = 0,
        priorDownloaded: Int = 0,
        progressAndNotesOnlyOverride: Boolean? = null
    ): SyncRunStats {
        val providerLabel = backend.displayName
        val progressAdapter = YandexDiskManager.moshi.adapter(BookProgressPayload::class.java)
        val manifestAdapter = YandexDiskManager.moshi.adapter(SyncManifestPayload::class.java)

        try {
            checkCancellation()
            progressTracker.startStage("Подготовка", 0, "Подключение к $providerLabel...")

            if (!backend.hasNetworkConnection(context)) {
                SyncErrorHandler.logError("SyncOrchestrator Network", Exception("No network connection for $providerLabel"), false)
                val errMsg = if (backend.provider == SyncProvider.KARADAV) {
                    "Нет подключения к домашней сети (Wi-Fi / LAN)"
                } else {
                    "Отсутствует подключение к интернету"
                }
                throw Exception(errMsg)
            }

            if (!backend.isConfigured(context)) {
                SyncErrorHandler.logError("SyncOrchestrator Config", Exception("$providerLabel is not configured"), false)
                val errMsg = when (backend.provider) {
                    SyncProvider.KARADAV -> "KaraDAV не настроен: укажите адрес сервера"
                    SyncProvider.YANDEX_DISK -> "Ошибка авторизации Яндекс Диска: отсутствует токен"
                }
                throw Exception(errMsg)
            }

            val syncFolder = try {
                backend.resolveSyncFolder(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SyncErrorHandler.logError("SyncOrchestrator", e, false)
                throw Exception("Не удалось получить путь папки синхронизации ($providerLabel): ${e.localizedMessage}", e)
            }

            Log.d(TAG, "Starting sync for $providerLabel in folder: $syncFolder")

            val progressFolder = backend.normalizePath("$syncFolder/Progress")
            val cloudProgressMap = java.util.concurrent.ConcurrentHashMap<String, BookProgressPayload>()

            checkCancellation()
            progressTracker.startStage("Подготовка", 0, "Проверка папок ($providerLabel)...")
            // Ensure sync and progress directories exist on the remote server
            if (!backend.ensureDirectory(context, syncFolder)) {
                throw java.io.IOException("Не удалось проверить или создать папку синхронизации ($providerLabel)")
            }
            checkCancellation()
            if (!backend.ensureDirectory(context, progressFolder)) {
                throw java.io.IOException("Не удалось проверить или создать папку прогресса ($providerLabel)")
            }
            checkCancellation()
            val db = AppDatabase.getDatabase(context)
            val bookDao = db.bookDao()
            val progressAndNotesOnly = progressAndNotesOnlyOverride ?: SyncSettingsManager.isSyncProgressAndNotesOnly(context)

            PreSyncLibraryScannerHelper.ensureLocalLibraryScanned(
                context = context,
                bookDao = bookDao,
                progressAndNotesOnly = progressAndNotesOnly,
                onStatus = { statusText ->
                    progressTracker.startStage("Поиск локальных книг", 0, "$statusText ($providerLabel)")
                }
            )
            checkCancellation()

            progressTracker.startStage("Синхронизация прогресса", 0, "Чтение прогресса ($providerLabel)...")
            val manifestPath = backend.normalizePath("$syncFolder/sync_index.json")
            val cloudManifest = try {
                val manifestStr = backend.downloadText(context, manifestPath)
                if (!manifestStr.isNullOrBlank()) manifestAdapter.fromJson(manifestStr) else null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

            checkCancellation()
            val allLocalBooks = try {
                bookDao.getAllBooksSync().toMutableList()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableListOf()
            }
            val deletedSha1s = try {
                db.deletedBookDao().getAllDeletedSha1s().toHashSet()
            } catch (_: Exception) {
                emptySet()
            }
            val deletedFileNames = try {
                db.deletedBookDao().getAllDeletedPaths()
                    .mapNotNull { p -> File(p).name.lowercase(java.util.Locale.ROOT).takeIf { it.isNotBlank() } }
                    .toHashSet()
            } catch (_: Exception) {
                emptySet()
            }
            val localBooksBySyncKey = HashMap<String, BookEntity>(allLocalBooks.size)
            val localBooksBySha1 = HashMap<String, BookEntity>(allLocalBooks.size)
            val localIndexBySha1 = HashMap<String, Int>(allLocalBooks.size)
            for ((idx, b) in allLocalBooks.withIndex()) {
                val fn = b.filePath?.let { File(it).name } ?: "${b.title}.fb2"
                val syncKey = SyncKeyHelper.getSyncKey(fn, b.sha1)
                if (syncKey.isNotEmpty()) {
                    localBooksBySyncKey[syncKey] = b
                }
                if (b.sha1.isNotEmpty()) {
                    localBooksBySha1[b.sha1] = b
                    localIndexBySha1[b.sha1] = idx
                }
            }
            val localDedupIndex = BookDeduplicationIndex(allLocalBooks)

            val hasManifest = cloudManifest != null && cloudManifest.items.isNotEmpty()
            if (hasManifest && cloudManifest != null) {
                Log.d(TAG, "[$providerLabel] Fast sync: Loaded cloud sync manifest with ${cloudManifest.items.size} items.")
                for (cloudProgress in cloudManifest.items) {
                    if (cloudProgress.sha1 in deletedSha1s) continue
                    val existing = cloudProgressMap[cloudProgress.sha1]
                    if (existing == null || cloudProgress.lastReadTime > existing.lastReadTime) {
                        cloudProgressMap[cloudProgress.sha1] = cloudProgress
                    }
                }
            }

            checkCancellation()
            val progressItems = run {
                var fetched: List<ResourceItem>? = null
                for (attempt in 0..1) {
                    checkCancellation()
                    if (!backend.hasNetworkConnection(context)) break
                    try {
                        val listRes = kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                            backend.listFilesFast(context, progressFolder)
                        }
                        if (listRes != null) {
                            fetched = listRes
                            break
                        }
                        if (attempt == 0 && backend.hasNetworkConnection(context)) {
                            Log.w(TAG, "[$providerLabel] Timeout listing Progress/; retrying once")
                            kotlinx.coroutines.delay(500L)
                        }
                    } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        if (SyncCancellationManager.isCancelled()) throw e
                        if (attempt == 0 && backend.hasNetworkConnection(context)) {
                            kotlinx.coroutines.delay(500L)
                        }
                    } catch (e: retrofit2.HttpException) {
                        if (e.code() == 401 || e.code() == 403) throw e
                        if (attempt == 0 && CloudProfileSyncHelper.isTransientTransferError(e) && backend.hasNetworkConnection(context)) {
                            Log.w(TAG, "[$providerLabel] Transient HTTP ${e.code()} listing Progress/; retrying once")
                            kotlinx.coroutines.delay(500L)
                        } else {
                            Log.e(TAG, "[$providerLabel] Failed to fetch progress files list (HTTP ${e.code()})", e)
                            break
                        }
                    } catch (e: Exception) {
                        if (e.message?.contains("401") == true) throw e
                        if (attempt == 0 && !CloudProfileSyncHelper.isFatalAuthOrHostFailure(e) && backend.hasNetworkConnection(context)) {
                            Log.w(TAG, "[$providerLabel] Error listing Progress/ (${e.message}); retrying once")
                            kotlinx.coroutines.delay(500L)
                        } else {
                            Log.e(TAG, "[$providerLabel] Failed to fetch progress files list", e)
                            break
                        }
                    }
                }
                fetched ?: emptyList()
            }

            val manifestCutoff = if (hasManifest && cloudManifest != null) cloudManifest.lastUpdated - 60_000L else 0L
            val itemsToFetch = progressItems.filter { item ->
                if (!item.name.endsWith(".json", ignoreCase = true)) return@filter false
                val keyFromName = item.name.removeSuffix(".json")
                val shaFromKey = if (keyFromName.contains("_")) keyFromName.substringAfterLast("_") else keyFromName
                if (shaFromKey in deletedSha1s || keyFromName in deletedSha1s) {
                    runCatching { backend.deleteFile(context, item.path) }
                    return@filter false
                }
                if (!hasManifest) return@filter true
                val modifiedMs = parseTimestamp(item.modified)
                !cloudProgressMap.containsKey(keyFromName) || modifiedMs == 0L || modifiedMs > manifestCutoff
            }

            if (itemsToFetch.isNotEmpty() || hasManifest) {
                val totalProgressStage = if (itemsToFetch.isNotEmpty()) itemsToFetch.size else cloudProgressMap.size
                progressTracker.startStage(
                    "Синхронизация прогресса",
                    totalProgressStage,
                    if (itemsToFetch.isEmpty()) "Быстрая синхронизация прогресса ($providerLabel)..." else "Синхронизация прогресса ($providerLabel)..."
                )
            }

            val failedProgressKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            if (itemsToFetch.isNotEmpty()) {
                val progressSemaphore = Semaphore(10)
                val progressFetchDone = java.util.concurrent.atomic.AtomicInteger(0)
                val progressFetchAborted = java.util.concurrent.atomic.AtomicBoolean(false)
                val consecutiveProgressFailures = java.util.concurrent.atomic.AtomicInteger(0)
                coroutineScope {
                    val progressJobs = itemsToFetch.map { item ->
                        async {
                            progressSemaphore.withPermit {
                                checkCancellation()
                                val itemSyncKey = item.name.removeSuffix(".json")
                                if (progressFetchAborted.get()) {
                                    failedProgressKeys.add(itemSyncKey)
                                    val done = progressFetchDone.incrementAndGet()
                                    synchronized(progressTracker) {
                                        progressTracker.updateProgress(
                                            done,
                                            itemsToFetch.size,
                                            "Пропуск прогресса ($providerLabel): $done из ${itemsToFetch.size}"
                                        )
                                    }
                                    return@withPermit
                                }
                                try {
                                    val cleanPath = backend.normalizePath(item.path.ifBlank { "$progressFolder/${item.name}" })
                                    var itemCompleted = false
                                    for (attempt in 0..1) {
                                        checkCancellation()
                                        if (progressFetchAborted.get() || !backend.hasNetworkConnection(context)) {
                                            if (!backend.hasNetworkConnection(context)) {
                                                progressFetchAborted.set(true)
                                            }
                                            break
                                        }
                                        val fetchOutcome = try {
                                            kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                                                backend.downloadTextDetailed(context, cleanPath)
                                            }
                                        } catch (e: CancellationException) {
                                            currentCoroutineContext().ensureActive()
                                            if (SyncCancellationManager.isCancelled()) throw e
                                            if (attempt == 0 && backend.hasNetworkConnection(context)) {
                                                kotlinx.coroutines.delay(500L)
                                                continue
                                            }
                                            break
                                        }
                                        when (fetchOutcome) {
                                            null -> {
                                                if (attempt == 0 && backend.hasNetworkConnection(context)) {
                                                    Log.w(TAG, "[$providerLabel] Timeout downloading progress for ${item.name}; retrying once")
                                                    kotlinx.coroutines.delay(500L)
                                                    continue
                                                }
                                                val streak = consecutiveProgressFailures.incrementAndGet()
                                                Log.w(TAG, "[$providerLabel] Timeout downloading progress for ${item.name} after retry (streak=$streak)")
                                                if (!backend.hasNetworkConnection(context) || streak >= 6) {
                                                    Log.w(TAG, "[$providerLabel] Aborting remaining progress downloads after $streak consecutive failures")
                                                    progressFetchAborted.set(true)
                                                }
                                            }
                                            is CloudTextResult.Found -> {
                                                consecutiveProgressFailures.set(0)
                                                itemCompleted = true
                                                val jsonStr = fetchOutcome.text
                                                val cloudProgress = if (jsonStr.isNotBlank()) {
                                                    runCatching { progressAdapter.fromJson(jsonStr) }.getOrNull()
                                                } else {
                                                    null
                                                }
                                                if (cloudProgress != null) {
                                                    if (cloudProgress.sha1 in deletedSha1s) {
                                                        runCatching { backend.deleteFile(context, item.path) }
                                                    } else {
                                                        cloudProgressMap.merge(cloudProgress.sha1, cloudProgress) { old, incoming ->
                                                            if (incoming.lastReadTime >= old.lastReadTime) incoming else old
                                                        }
                                                    }
                                                }
                                                break
                                            }
                                            is CloudTextResult.NotFound -> {
                                                consecutiveProgressFailures.set(0)
                                                itemCompleted = true
                                                break
                                            }
                                            is CloudTextResult.Error -> {
                                                if (CloudProfileSyncHelper.isFatalAuthOrHostFailure(fetchOutcome.error)) {
                                                    Log.e(TAG, "[$providerLabel] Fatal auth/host error downloading progress for ${item.name}", fetchOutcome.error)
                                                    progressFetchAborted.set(true)
                                                    break
                                                }
                                                if (attempt == 0 && CloudProfileSyncHelper.isTransientTransferError(fetchOutcome.error) && backend.hasNetworkConnection(context)) {
                                                    Log.w(TAG, "[$providerLabel] Transient error downloading progress for ${item.name}; retrying once")
                                                    kotlinx.coroutines.delay(500L)
                                                    continue
                                                }
                                                val streak = consecutiveProgressFailures.incrementAndGet()
                                                Log.e(TAG, "[$providerLabel] Error downloading progress for ${item.name} (streak=$streak)", fetchOutcome.error)
                                                if (!backend.hasNetworkConnection(context) || streak >= 6) {
                                                    progressFetchAborted.set(true)
                                                }
                                                break
                                            }
                                        }
                                    }
                                    if (!itemCompleted) {
                                        failedProgressKeys.add(itemSyncKey)
                                    }
                                } catch (e: CancellationException) {
                                    currentCoroutineContext().ensureActive()
                                    if (SyncCancellationManager.isCancelled()) throw e
                                    failedProgressKeys.add(itemSyncKey)
                                    Log.w(TAG, "[$providerLabel] Progress download cancelled for ${item.name}: ${e.message}")
                                    if (!backend.hasNetworkConnection(context)) {
                                        progressFetchAborted.set(true)
                                    }
                                } catch (e: Exception) {
                                    failedProgressKeys.add(itemSyncKey)
                                    Log.e(TAG, "[$providerLabel] Error downloading progress for ${item.name}", e)
                                    if (CloudProfileSyncHelper.isFatalAuthOrHostFailure(e) || !backend.hasNetworkConnection(context)) {
                                        progressFetchAborted.set(true)
                                    }
                                } finally {
                                    val done = progressFetchDone.incrementAndGet()
                                    synchronized(progressTracker) {
                                        progressTracker.updateProgress(
                                            done,
                                            itemsToFetch.size,
                                            "Загрузка прогресса ($providerLabel): $done из ${itemsToFetch.size}"
                                        )
                                    }
                                }
                            }
                        }
                    }
                    progressJobs.awaitAll()
                }
            }

            checkCancellation()
            // Apply merged cloud progress to local DB, SharedPreferences, and SafeProgressManager
            val readerPrefs = context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
            val safeProgressManager = SafeProgressManager.getInstance(context)
            val syncDeviceId = SyncSettingsManager.getDeviceId(context)
            val protectedLocalSha1s = HashSet<String>()
            val orderedCloudProgress = cloudProgressMap.values.sortedWith(
                compareByDescending<BookProgressPayload> { it.lastReadTime }
                    .thenByDescending { it.charOffset }
            )
            for (cloudProgress in orderedCloudProgress) {
                checkCancellation()
                val localBook = BookReadingStatus.findMatchingLocalBook(
                    cloud = cloudProgress,
                    localBooks = allLocalBooks,
                    bySyncKey = localBooksBySyncKey,
                    bySha1 = localBooksBySha1,
                    dedupIndex = localDedupIndex
                )
                if (localBook != null) {
                    if (cloudProgress.history.isNotEmpty()) {
                        PositionHistoryManager.mergeWithCloudHistory(context, localBook.sha1, cloudProgress.history)
                    }
                    val resolved = BookReadingStatus.resolveIncomingCloudProgress(localBook, cloudProgress)
                    if (resolved != null) {
                        bookDao.updateProgressAndPage(
                            sha1 = localBook.sha1,
                            charOffset = resolved.charOffset,
                            pageIndex = resolved.pageIndex,
                            totalChars = resolved.totalChars,
                            timestamp = resolved.lastReadTime
                        )
                        if (cloudProgress.anchorSnippet.isNotBlank()) {
                            ReadingPositionAnchorHelper.saveLastAnchorSnippet(
                                context,
                                localBook.sha1,
                                cloudProgress.anchorSnippet
                            )
                        }
                        PositionHistoryManager.clearPendingCloudConflict(context, localBook.sha1)
                        val updatedLocalBook = localBook.copy(
                            currentProgressChar = resolved.charOffset,
                            currentPageIndex = resolved.pageIndex,
                            totalCharacters = resolved.totalChars,
                            lastReadTime = resolved.lastReadTime
                        )
                        if (localBook.sha1.isNotEmpty()) {
                            localBooksBySha1[localBook.sha1] = updatedLocalBook
                            localIndexBySha1[localBook.sha1]?.let { idx -> allLocalBooks[idx] = updatedLocalBook }
                        }
                        val updatedFn = updatedLocalBook.filePath?.let { File(it).name } ?: "${updatedLocalBook.title}.fb2"
                        val updatedSyncKey = SyncKeyHelper.getSyncKey(updatedFn, updatedLocalBook.sha1)
                        if (updatedSyncKey.isNotEmpty()) {
                            localBooksBySyncKey[updatedSyncKey] = updatedLocalBook
                        }
                        localDedupIndex.addOrUpdate(updatedLocalBook)
                        readerPrefs.edit()
                            .putInt("book_page_${localBook.sha1}", resolved.pageIndex)
                            .putInt("book_char_offset_${localBook.sha1}", resolved.charOffset)
                            .putLong("book_last_timestamp_${localBook.sha1}", resolved.lastReadTime)
                            .apply()
                        safeProgressManager.saveProgressWithTimestamp(
                            bookId = localBook.sha1,
                            pageIndex = resolved.pageIndex,
                            totalPages = 0,
                            textOffset = resolved.charOffset,
                            timestamp = resolved.lastReadTime
                        )
                        Log.d(TAG, "[$providerLabel] Updated local progress for: ${localBook.title} (offset: ${resolved.charOffset}/${resolved.totalChars})")
                    } else {
                        val dismissed = SyncSettingsManager.isCloudConflictDismissed(
                            context,
                            localBook.sha1,
                            cloudProgress.lastReadTime,
                            cloudProgress.charOffset
                        )
                        val isAnotherDevice = cloudProgress.deviceId.isBlank() || cloudProgress.deviceId != syncDeviceId
                        val neverPushedHere = SyncSettingsManager.getLastPushedOffset(context, localBook.sha1) < 0
                        val shouldProtectCloudAhead = BookReadingStatus.isLocalFarBehindCloud(localBook, cloudProgress) &&
                            (isAnotherDevice || neverPushedHere) &&
                            !dismissed
                        val shouldRecordBackwardRegression = BookReadingStatus.isBackwardRegression(localBook, cloudProgress) &&
                            cloudProgress.lastReadTime > localBook.lastReadTime &&
                            !dismissed
                        if (shouldProtectCloudAhead) {
                            protectedLocalSha1s.add(localBook.sha1)
                            Log.w(
                                TAG,
                                "[$providerLabel] Protecting cloud progress for '${localBook.title}' (local=${localBook.currentProgressChar} p${localBook.currentPageIndex}, cloud=${cloudProgress.charOffset} p${cloudProgress.page})"
                            )
                        }
                        if (shouldProtectCloudAhead || shouldRecordBackwardRegression) {
                            PositionHistoryManager.savePendingCloudConflict(
                                context = context,
                                sha1 = localBook.sha1,
                                backendName = backend.displayName,
                                payload = cloudProgress
                            )
                        }
                    }
                }
            }

            checkCancellation()
            var updatedMetaRevisions: Map<String, Long> = cloudManifest?.metaRevisions.orEmpty()
            progressTracker.startStage("Синхронизация заметок и закладок", 0, "Синхронизация заметок и закладок ($providerLabel)...")
            CloudProgressSyncHelper.syncBookMetaWithBackend(
                context = context,
                backend = backend,
                resolvedFolder = syncFolder,
                knownMetaRevisions = cloudManifest?.metaRevisions.orEmpty(),
                onMetaRevisionsUpdated = { updatedMetaRevisions = it },
                onProgress = { done, total, label ->
                    synchronized(progressTracker) {
                        progressTracker.updateProgress(done, total, "$label ($providerLabel): $done из $total")
                    }
                }
            )

            checkCancellation()
            val profileStepTotal = 2 +
                (if (SyncSettingsManager.isSyncProfileAndTtsEnabled(context)) 2 else 0) +
                (if (SyncSettingsManager.isSyncReadingStatsEnabled(context)) 1 else 0)
            progressTracker.startStage("Синхронизация профиля", profileStepTotal, "Синхронизация профиля и статистики ($providerLabel)...")
            val profileSyncStartedAt = System.currentTimeMillis()
            val profileSyncTimestamps = try {
                CloudProfileSyncHelper.syncAllProfileData(
                    context = context,
                    backend = backend,
                    resolvedFolder = syncFolder,
                    knownManifest = cloudManifest,
                    onProgress = { step, total, label ->
                        progressTracker.updateProgress(step, total, "$label ($providerLabel)...")
                    }
                )
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) throw e
                Log.w(TAG, "[$providerLabel] Profile sync cancelled unexpectedly: ${e.message}")
                ProfileSyncTimestamps(
                    profileUpdatedAt = cloudManifest?.profileUpdatedAt ?: 0L,
                    libraryFlagsUpdatedAt = cloudManifest?.libraryFlagsUpdatedAt ?: 0L,
                    ttsDictionaryUpdatedAt = cloudManifest?.ttsDictionaryUpdatedAt ?: 0L,
                    readingStatsUpdatedAt = cloudManifest?.readingStatsUpdatedAt ?: 0L,
                    bookMetadataUpdatedAt = cloudManifest?.bookMetadataUpdatedAt ?: 0L
                )
            } catch (t: Throwable) {
                Log.w(TAG, "[$providerLabel] Profile sync failed; continuing main sync: ${t.javaClass.simpleName}: ${t.message}", t)
                ProfileSyncTimestamps(
                    profileUpdatedAt = cloudManifest?.profileUpdatedAt ?: 0L,
                    libraryFlagsUpdatedAt = cloudManifest?.libraryFlagsUpdatedAt ?: 0L,
                    ttsDictionaryUpdatedAt = cloudManifest?.ttsDictionaryUpdatedAt ?: 0L,
                    readingStatsUpdatedAt = cloudManifest?.readingStatsUpdatedAt ?: 0L,
                    bookMetadataUpdatedAt = cloudManifest?.bookMetadataUpdatedAt ?: 0L
                )
            }
            Log.d(TAG, "[$providerLabel] Profile sync stage finished in ${System.currentTimeMillis() - profileSyncStartedAt}ms")

            val uploadedCount = java.util.concurrent.atomic.AtomicInteger(0)
            val downloadedCount = java.util.concurrent.atomic.AtomicInteger(0)

            if (!progressAndNotesOnly) {
            // Stage 1: Получение списка файлов
            checkCancellation()
            progressTracker.startStage("Получение списка файлов", 0, "Получение списка файлов ($providerLabel)...")
            val cloudFiles = try {
                backend.listFiles(context, syncFolder).filter { item ->
                    val name = item.name.lowercase()
                    BookFormatHelper.isSupported(name) || name.endsWith(".zip")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "[$providerLabel] Stage 1: Failed to retrieve file list from $syncFolder", e)
                throw Exception("Не удалось получить список файлов ($providerLabel): ${e.localizedMessage}", e)
            }
            Log.d(TAG, "[$providerLabel] Found ${cloudFiles.size} candidate files in $syncFolder")

            val filteredCloudFiles = cloudFiles.filter {
                BookFormatHelper.isCloudBookCandidate(it.name, it.size)
            }
            val cloudFileByPath = filteredCloudFiles.associateBy { backend.normalizePath(it.path) }

            if (filteredCloudFiles.isEmpty()) {
                progressTracker.finishStage("Сравнение с библиотекой", "Книг в папке $providerLabel не найдено.")
            }

            // Stage 2: Анализ файлов (вычисление или получение SHA-1 из кэша)
            progressTracker.startStage("Анализ файлов", filteredCloudFiles.size, "Анализ файлов ($providerLabel)...")
            val cloudSha1Map = java.util.concurrent.ConcurrentHashMap<String, String>()
            val cloudSha1ToPath = java.util.concurrent.ConcurrentHashMap<String, String>()
            val nonBookCloudPaths = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

            val processedCount = java.util.concurrent.atomic.AtomicInteger(0)
            val semaphore = Semaphore(8)

            val localBooks = allLocalBooks
            val localBooksMapByName = HashMap<String, String>(localBooks.size * 2)
            for (b in localBooks) {
                val sha = b.sha1
                val fn = b.filePath?.let { File(it).name.lowercase(java.util.Locale.ROOT) } ?: ""
                if (fn.isNotEmpty() && sha.isNotEmpty()) {
                    localBooksMapByName[fn] = sha
                    val fnNoExt = fn.substringBeforeLast(".")
                    localBooksMapByName[fnNoExt] = sha
                    if (fnNoExt.endsWith(".fb2")) {
                        localBooksMapByName[fnNoExt.substringBeforeLast(".fb2")] = sha
                    }
                }
            }

            coroutineScope {
                val jobs = filteredCloudFiles.map { file ->
                    async {
                        semaphore.withPermit {
                            checkCancellation()

                            val normalizedPath = backend.normalizePath(file.path)
                            val cacheKey = backend.cachePathKey(normalizedPath)
                            val fileLowerName = file.name.lowercase(java.util.Locale.ROOT)
                            val fileBaseName = fileLowerName.substringBeforeLast(".")
                            val fileBaseNoFb2 = if (fileBaseName.endsWith(".fb2")) fileBaseName.substringBeforeLast(".fb2") else fileBaseName

                            try {
                                var sha1: String? = null

                                // 1. Проверяем кэш
                                val cachedEntry = cacheManager.getByPath(cacheKey)
                                val cachedSha = cachedEntry?.sha1 ?: ""
                                val cachedSize = cachedEntry?.size ?: 0L
                                val cloudSize = file.size ?: 0L
                                val sizeMatches = cachedSize == 0L || cloudSize == 0L || cachedSize == cloudSize
                                val modMatches = cachedEntry?.lastModified.isNullOrEmpty() || file.modified.isNullOrEmpty() || cachedEntry?.lastModified == file.modified
                                if (cachedEntry != null && cachedSha == CloudFileCache.NON_BOOK_MARKER && sizeMatches && modMatches) {
                                    nonBookCloudPaths.add(normalizedPath)
                                    return@withPermit
                                }
                                val isValidSha = cachedSha.isNotEmpty() &&
                                    cachedSha != CloudFileCache.NON_BOOK_MARKER &&
                                    cachedSha != fileLowerName &&
                                    !cachedSha.endsWith(".epub", ignoreCase = true) &&
                                    !cachedSha.contains("/")
                                if (cachedEntry != null && isValidSha && sizeMatches && modMatches) {
                                    sha1 = cachedEntry.sha1
                                }

                                // 2. Проверяем локальные книги по совпадению имени
                                if (sha1 == null) {
                                    val matchedSha1 = localBooksMapByName[fileLowerName]
                                        ?: localBooksMapByName[fileBaseName]
                                        ?: localBooksMapByName[fileBaseNoFb2]

                                    if (matchedSha1 != null) {
                                        sha1 = matchedSha1
                                        cacheManager.save(sha1, cacheKey, file.modified ?: "", file.size ?: 0L)
                                        Log.d(TAG, "[$providerLabel] Matched local book by filename for ${file.name}: $sha1")
                                    }
                                }

                                // 3. Скачиваем временно для вычисления SHA-1
                                val likelyDeletedByFilename = fileLowerName in deletedFileNames ||
                                    deletedFileNames.any { isFb2OrFb3ZipCompatible(file.name, it) }
                                if (sha1 == null && !likelyDeletedByFilename) {
                                    Log.d(TAG, "[$providerLabel] Analyzing cloud file SHA-1: ${file.name}")
                                    val tempFile = File(context.cacheDir, "temp_sha_${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}_${file.name}")
                                    try {
                                        val success = backend.downloadFile(context, normalizedPath, tempFile)
                                        if (success) {
                                            val isGenericZip = fileLowerName.endsWith(".zip") &&
                                                !fileLowerName.endsWith(".fb2.zip") &&
                                                !fileLowerName.endsWith(".fb3.zip")
                                            val finalSize = if ((file.size ?: 0L) > 0L) file.size!! else tempFile.length()
                                            if (isGenericZip && !com.nightread.app.scanner.processors.ZipProcessor.hasSupportedBookInside(tempFile)) {
                                                nonBookCloudPaths.add(normalizedPath)
                                                cacheManager.save(CloudFileCache.NON_BOOK_MARKER, cacheKey, file.modified ?: "", finalSize)
                                            } else {
                                                sha1 = sha1Extractor.extractSha1(tempFile)
                                                if (!sha1.isNullOrEmpty()) {
                                                    cacheManager.save(sha1, cacheKey, file.modified ?: "", finalSize)
                                                } else if (isGenericZip) {
                                                    nonBookCloudPaths.add(normalizedPath)
                                                    cacheManager.save(CloudFileCache.NON_BOOK_MARKER, cacheKey, file.modified ?: "", finalSize)
                                                }
                                            }
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: retrofit2.HttpException) {
                                        if (e.code() == 401 || e.code() == 403) throw e
                                        Log.e(TAG, "[$providerLabel] HTTP ${e.code()} analyzing SHA-1 for ${file.name}", e)
                                    } catch (e: Exception) {
                                        if (e.message?.contains("401") == true) throw e
                                        Log.e(TAG, "[$providerLabel] Error calculating SHA-1 for ${file.name}", e)
                                    } finally {
                                        try {
                                            if (tempFile.exists()) tempFile.delete()
                                        } catch (_: Exception) {
                                        }
                                    }
                                }

                                if (!sha1.isNullOrEmpty() && sha1 != CloudFileCache.NON_BOOK_MARKER) {
                                    cloudSha1Map[normalizedPath] = sha1
                                    cloudSha1ToPath[sha1] = normalizedPath
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                SyncErrorHandler.logError("SyncOrchestrator Stage 2 ($providerLabel)", e, true)
                            } finally {
                                val processed = processedCount.incrementAndGet()
                                synchronized(progressTracker) {
                                    progressTracker.updateProgress(
                                        processed,
                                        filteredCloudFiles.size,
                                        "Анализ файлов ($providerLabel): $processed из ${filteredCloudFiles.size}"
                                    )
                                }
                            }
                        }
                    }
                }
                jobs.awaitAll()
            }

            // Stage 3: Сравнение с локальной библиотекой
            checkCancellation()
            progressTracker.startStage("Сравнение с библиотекой", 0, "Сравнение с библиотекой ($providerLabel)...")

            val localBooksList = allLocalBooks
            val localBooksByLowerFileName = HashMap<String, BookEntity>(localBooksList.size)
            for (b in localBooksList) {
                val fn = b.filePath?.let { File(it).name.lowercase(java.util.Locale.ROOT) }
                if (!fn.isNullOrEmpty() && !localBooksByLowerFileName.containsKey(fn)) {
                    localBooksByLowerFileName[fn] = b
                }
            }
            val toDownloadPaths = mutableListOf<String>()
            val toDeleteCloudBooks = mutableListOf<CloudDeletionItem>()
            val cloudKeysSet = mutableSetOf<String>()
            val matchedLocalSha1s = mutableSetOf<String>()
            val cloudNamesLower = mutableSetOf<String>()
            val cloudNamesRaw = mutableListOf<String>()

            for (cloudFile in filteredCloudFiles) {
                val normalizedPath = backend.normalizePath(cloudFile.path)
                val cacheKey = backend.cachePathKey(normalizedPath)
                if (normalizedPath in nonBookCloudPaths) continue
                val cloudSha1 = cloudSha1Map[normalizedPath]
                if (!cloudSha1.isNullOrEmpty()) cloudKeysSet.add(cloudSha1)

                val cloudName = cloudFile.name
                val cloudNameLower = cloudName.lowercase(java.util.Locale.ROOT)
                val isUnverifiedGenericZip = cloudSha1.isNullOrEmpty() &&
                    cloudNameLower.endsWith(".zip") &&
                    !cloudNameLower.endsWith(".fb2.zip") &&
                    !cloudNameLower.endsWith(".fb3.zip")
                if (isUnverifiedGenericZip) continue
                cloudNamesLower.add(cloudNameLower)
                cloudNamesRaw.add(cloudName)

                var matchedBook: BookEntity? = null

                if (!cloudSha1.isNullOrEmpty()) {
                    matchedBook = localBooksBySha1[cloudSha1]
                }
                if (matchedBook == null) {
                    matchedBook = localBooksByLowerFileName[cloudNameLower]
                }
                if (matchedBook == null) {
                    matchedBook = localBooksList.firstOrNull { b ->
                        val fn = b.filePath?.let { File(it).name } ?: ""
                        fn.isNotEmpty() && isFb2OrFb3ZipCompatible(cloudName, fn)
                    }
                }
                if (matchedBook == null) {
                    val cloudStemNorm = BookDeduplicator.normalizeTitle(cloudName)
                    if (cloudStemNorm.isNotEmpty() && !BookDeduplicator.isGenericOrNumericTitle(cloudStemNorm)) {
                        matchedBook = localBooksList.firstOrNull { b ->
                            val bTitleNorm = BookDeduplicator.normalizeTitle(b.title)
                            bTitleNorm.isNotEmpty() &&
                                !BookDeduplicator.isGenericOrNumericTitle(bTitleNorm) &&
                                bTitleNorm == cloudStemNorm
                        }
                    }
                }

                if (matchedBook != null) {
                    matchedLocalSha1s.add(matchedBook.sha1)
                    if (cloudSha1 != matchedBook.sha1) {
                        try {
                            cacheManager.save(matchedBook.sha1, cacheKey, cloudFile.modified ?: "", cloudFile.size ?: 0L)
                        } catch (e: Exception) {
                            Log.e(TAG, "Error updating cacheManager for matched book $cloudName", e)
                        }
                    }
                    val rawMatchedPath = matchedBook.filePath.orEmpty()
                    val hasLocalFile = rawMatchedPath.startsWith("content://") ||
                        (rawMatchedPath.isNotBlank() && File(rawMatchedPath.removePrefix("file://")).let { it.exists() && it.length() > 0L })
                    if (!hasLocalFile) {
                        Log.w(TAG, "[$providerLabel] Matched local book '${matchedBook.title}' is missing physical file ($rawMatchedPath), scheduling cloud re-download")
                        toDownloadPaths.add(normalizedPath)
                    }
                } else {
                    val deletedBySha1 = !cloudSha1.isNullOrEmpty() && cloudSha1 in deletedSha1s
                    val deletedByName = cloudSha1.isNullOrEmpty() && (
                        cloudNameLower in deletedFileNames ||
                            deletedFileNames.any { isFb2OrFb3ZipCompatible(cloudName, it) }
                        )
                    if (deletedBySha1 || deletedByName) {
                        Log.d(TAG, "[$providerLabel] Skipping deleted book from cloud download and marking for deletion: $cloudName")
                        toDeleteCloudBooks.add(
                            CloudDeletionItem(
                                path = normalizedPath,
                                cacheKey = cacheKey,
                                sha1 = cloudSha1,
                                fileName = cloudName
                            )
                        )
                    } else {
                        toDownloadPaths.add(normalizedPath)
                    }
                }
            }

            // Also check if any deletedSha1 has cached paths present in this cloud folder
            try {
                val cachedDeleted = cacheManager.getBySha1s(deletedSha1s.toList())
                for (cached in cachedDeleted) {
                    val normCached = backend.normalizePath(cached.path)
                    if (cloudFileByPath.containsKey(normCached) && toDeleteCloudBooks.none { it.path == normCached }) {
                        val fileItem = cloudFileByPath[normCached]
                        toDeleteCloudBooks.add(
                            CloudDeletionItem(
                                path = normCached,
                                cacheKey = backend.cachePathKey(normCached),
                                sha1 = cached.sha1,
                                fileName = fileItem?.name ?: File(normCached).name
                            )
                        )
                        Log.d(TAG, "[$providerLabel] Matched deleted book by cache: ${cached.path} (${cached.sha1})")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "[$providerLabel] Error checking cached deleted books", e)
            }

            val toUploadBooks = localBooksList.filter { book ->
                val path = book.filePath ?: return@filter false
                val localFile = File(path)
                if (!localFile.exists() || !localFile.isFile) return@filter false
                val fnRaw = localFile.name
                val fnLower = fnRaw.lowercase(java.util.Locale.ROOT)
                if (fnLower.endsWith(".zip") && !fnLower.endsWith(".fb2.zip") && !fnLower.endsWith(".fb3.zip")) {
                    if (!com.nightread.app.scanner.processors.ZipProcessor.hasSupportedBookInside(localFile)) {
                        return@filter false
                    }
                }
                val sha = book.sha1
                val alreadyMatched = matchedLocalSha1s.contains(sha) || cloudKeysSet.contains(sha)
                val nameInCloud = fnRaw.isNotEmpty() && (cloudNamesLower.contains(fnLower) || cloudNamesRaw.any { isFb2OrFb3ZipCompatible(it, fnRaw) })
                !alreadyMatched && !nameInCloud
            }

            progressTracker.updateStats(
                toUpload = toUploadBooks.size,
                toDownload = toDownloadPaths.size,
                uploaded = priorUploaded,
                downloaded = priorDownloaded
            )

            Log.d(TAG, "[$providerLabel] To upload: ${toUploadBooks.size}, To download: ${toDownloadPaths.size}, To delete from cloud: ${toDeleteCloudBooks.size}")

            // Удаление удалённых книг из облака (Yandex Диск / WebDAV)
            if (toDeleteCloudBooks.isNotEmpty()) {
                checkCancellation()
                progressTracker.startStage("Удаление из облака", toDeleteCloudBooks.size, "Удаление удалённых книг ($providerLabel)...")
                val deleteSemaphore = Semaphore(4)
                coroutineScope {
                    val delJobs = toDeleteCloudBooks.map { item ->
                        async {
                            deleteSemaphore.withPermit {
                                checkCancellation()
                                try {
                                    val deleted = backend.deleteFile(context, item.path)
                                    Log.d(TAG, "[$providerLabel] Deleted remote book ${item.fileName} (success=$deleted)")
                                    cacheManager.deleteByPath(item.cacheKey)
                                    cacheManager.deleteByPath(item.path)

                                    val itemSha1 = item.sha1
                                    val syncKey = if (!itemSha1.isNullOrEmpty()) {
                                        SyncKeyHelper.getSyncKey(item.fileName, itemSha1)
                                    } else null

                                    if (!syncKey.isNullOrEmpty()) {
                                        backend.deleteFile(context, backend.normalizePath("$progressFolder/$syncKey.json"))
                                        backend.deleteFile(context, backend.normalizePath("$syncFolder/Meta/$syncKey.json"))
                                    }
                                    if (!itemSha1.isNullOrEmpty()) {
                                        backend.deleteFile(context, backend.normalizePath("$progressFolder/$itemSha1.json"))
                                        backend.deleteFile(context, backend.normalizePath("$syncFolder/Meta/$itemSha1.json"))
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Log.w(TAG, "[$providerLabel] Failed deleting remote book ${item.fileName}", e)
                                }
                            }
                        }
                    }
                    delJobs.awaitAll()
                }
            }

            // Stage 4: Загрузка на сервер/диск (Upload)
            val uploadProcessedCount = java.util.concurrent.atomic.AtomicInteger(0)
            val uploadFailures = java.util.concurrent.atomic.AtomicInteger(0)
            val lastUploadError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            if (toUploadBooks.isNotEmpty()) {
                checkCancellation()
                progressTracker.startStage("Загрузка на диск", toUploadBooks.size, "Загрузка книг ($providerLabel)...")
                val uploadSemaphore = Semaphore(8)
                val activeUploadFileToken = java.util.concurrent.atomic.AtomicReference<String?>(null)
                coroutineScope {
                    val jobs = toUploadBooks.map { book ->
                        async {
                            uploadSemaphore.withPermit {
                                checkCancellation()
                                var claimedTokenPath: String? = null
                                try {
                                    val localFile = book.filePath?.let { File(it) }
                                    val originalName = localFile?.name ?: "${book.title}.fb2"
                                    if (localFile != null && localFile.exists()) {
                                        val remotePath = backend.normalizePath("$syncFolder/$originalName")
                                        val cacheKey = backend.cachePathKey(remotePath)

                                        if (activeUploadFileToken.compareAndSet(null, remotePath)) {
                                            claimedTokenPath = remotePath
                                            progressTracker.updateFileTransfer(
                                                fileName = originalName,
                                                bytesTransferred = 0L,
                                                totalBytes = localFile.length()
                                            )
                                        }

                                        val success = backend.uploadFile(context, localFile, remotePath) { written, total ->
                                            if (activeUploadFileToken.get() == remotePath ||
                                                activeUploadFileToken.compareAndSet(null, remotePath)
                                            ) {
                                                claimedTokenPath = remotePath
                                                progressTracker.updateFileTransfer(
                                                    fileName = originalName,
                                                    bytesTransferred = written,
                                                    totalBytes = total
                                                )
                                            }
                                        }
                                        if (success) {
                                            uploadedCount.incrementAndGet()
                                            try {
                                                val meta = backend.getFileMetadata(context, remotePath)
                                                val modified = meta?.modified ?: ""
                                                val size = meta?.size ?: localFile.length()
                                                cacheManager.save(book.sha1, cacheKey, modified, size)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                Log.e(TAG, "[$providerLabel] Error caching metadata after upload", e)
                                            }
                                        } else {
                                            uploadFailures.incrementAndGet()
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    uploadFailures.incrementAndGet()
                                    lastUploadError.compareAndSet(null, e)
                                    SyncErrorHandler.logError("SyncOrchestrator Upload ($providerLabel)", e, true)
                                } finally {
                                    claimedTokenPath?.let { tokenPath ->
                                        activeUploadFileToken.compareAndSet(tokenPath, null)
                                    }
                                    val processed = uploadProcessedCount.incrementAndGet()
                                    val currentUploaded = priorUploaded + uploadedCount.get()
                                    synchronized(progressTracker) {
                                        progressTracker.updateProgress(processed, toUploadBooks.size, "Загрузка ($providerLabel): $processed из ${toUploadBooks.size}")
                                        progressTracker.updateStats(
                                            toUpload = toUploadBooks.size,
                                            toDownload = toDownloadPaths.size,
                                            uploaded = currentUploaded,
                                            downloaded = priorDownloaded
                                        )
                                    }
                                }
                            }
                        }
                    }
                    jobs.awaitAll()
                }
            }

            progressTracker.clearFileTransfer()

            // Stage 5: Скачивание (Download)
            val downloadProcessedCount = java.util.concurrent.atomic.AtomicInteger(0)
            val downloadFailures = java.util.concurrent.atomic.AtomicInteger(0)
            val lastDownloadError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            val booksDirectory = getLocalBooksDirectory()

            if (toDownloadPaths.isNotEmpty()) {
                checkCancellation()
                progressTracker.startStage("Скачивание с диска", toDownloadPaths.size, "Скачивание книг ($providerLabel)...")
                val downloadSemaphore = Semaphore(8)
                val downloadDedupIndex = BookDeduplicationIndex(localBooksBySha1.values)
                val downloadCloudProgressIndex = BookReadingStatus.CloudProgressIndex(cloudProgressMap)
                val dedupMutex = Mutex()
                coroutineScope {
                    val jobs = toDownloadPaths.map { remotePath ->
                        async {
                            downloadSemaphore.withPermit {
                                checkCancellation()

                                val originalName = File(remotePath).name
                                val cacheKey = backend.cachePathKey(remotePath)
                                val tempFile = File(context.cacheDir, "temp_down_${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}_$originalName")
                                try {
                                    val success = backend.downloadFile(context, remotePath, tempFile)
                                    if (!success || !tempFile.exists()) {
                                        downloadFailures.incrementAndGet()
                                    } else {
                                        val parsed = CloudBookParser.parseDownloadedBook(tempFile, originalName, context)
                                        if (parsed == null) {
                                            Log.w(TAG, "[$providerLabel] Skipping downloaded non-book file: $originalName")
                                            try {
                                                val cloudModified = cloudFileByPath[remotePath]?.modified ?: ""
                                                cacheManager.save(CloudFileCache.NON_BOOK_MARKER, cacheKey, cloudModified, tempFile.length())
                                            } catch (_: Exception) {
                                            }
                                            return@withPermit
                                        }

                                        val finalSha1 = parsed.sha1
                                        if (finalSha1 in deletedSha1s) {
                                            Log.d(TAG, "[$providerLabel] Deleting downloaded book from cloud (deleted by user): $originalName ($finalSha1)")
                                            parsed.coverPath?.let { cp ->
                                                runCatching { File(cp).delete() }
                                            }
                                            try {
                                                backend.deleteFile(context, remotePath)
                                                cacheManager.deleteByPath(cacheKey)
                                                cacheManager.deleteByPath(remotePath)
                                                val syncKey = SyncKeyHelper.getSyncKey(originalName, finalSha1)
                                                backend.deleteFile(context, backend.normalizePath("$progressFolder/$syncKey.json"))
                                                backend.deleteFile(context, backend.normalizePath("$progressFolder/$finalSha1.json"))
                                                backend.deleteFile(context, backend.normalizePath("$syncFolder/Meta/$syncKey.json"))
                                                backend.deleteFile(context, backend.normalizePath("$syncFolder/Meta/$finalSha1.json"))
                                            } catch (e: Exception) {
                                                Log.w(TAG, "[$providerLabel] Error deleting remote book for $originalName after parse", e)
                                            }
                                            return@withPermit
                                        }

                                        val finalTitle = parsed.title
                                        val finalAuthor = parsed.author

                                        try {
                                            val baseBook = BookEntity(
                                                sha1 = finalSha1,
                                                title = finalTitle,
                                                author = finalAuthor,
                                                category = "Локальные",
                                                filePath = File(booksDirectory, originalName).absolutePath,
                                                series = parsed.series,
                                                seriesIndex = parsed.seriesIndex,
                                                language = parsed.language,
                                                fileSize = tempFile.length(),
                                                review = null,
                                                isFavorite = false,
                                                coverPath = parsed.coverPath,
                                                annotation = parsed.annotation,
                                                coverGradientStart = getRandomGradientStartColor(),
                                                coverGradientEnd = getRandomGradientEndColor()
                                            )
                                            val syncKey = SyncKeyHelper.getSyncKey(originalName, finalSha1)
                                            val cloudProgress = downloadCloudProgressIndex.findMatch(baseBook, syncKey)
                                            val resolvedCloud = if (cloudProgress != null) {
                                                BookReadingStatus.resolveIncomingCloudProgress(baseBook, cloudProgress)
                                            } else {
                                                null
                                            }
                                            val candidateBook = if (resolvedCloud != null) {
                                                baseBook.copy(
                                                    currentProgressChar = resolvedCloud.charOffset,
                                                    currentPageIndex = resolvedCloud.pageIndex,
                                                    totalCharacters = resolvedCloud.totalChars,
                                                    lastReadTime = resolvedCloud.lastReadTime
                                                )
                                            } else {
                                                baseBook
                                            }

                                            dedupMutex.withLock {
                                                val dupMatch = downloadDedupIndex.findDuplicate(candidateBook)
                                                val existingValidFile = dupMatch?.existing?.filePath?.let { File(it).exists() } == true

                                                if (dupMatch != null && existingValidFile) {
                                                    val merged = BookDeduplicator.mergeDuplicate(
                                                        dupMatch.existing,
                                                        candidateBook.copy(filePath = dupMatch.existing.filePath)
                                                    )
                                                    if (merged != dupMatch.existing) {
                                                        bookDao.updateBook(merged)
                                                        downloadDedupIndex.addOrUpdate(merged)
                                                        if (merged.lastReadTime > dupMatch.existing.lastReadTime && BookReadingStatus.hasStartedReading(merged)) {
                                                            readerPrefs.edit()
                                                                .putInt("book_page_${merged.sha1}", merged.currentPageIndex)
                                                                .putInt("book_char_offset_${merged.sha1}", merged.currentProgressChar)
                                                                .putLong("book_last_timestamp_${merged.sha1}", merged.lastReadTime)
                                                                .apply()
                                                            safeProgressManager.saveProgressWithTimestamp(
                                                                bookId = merged.sha1,
                                                                pageIndex = merged.currentPageIndex,
                                                                totalPages = 0,
                                                                textOffset = merged.currentProgressChar,
                                                                timestamp = merged.lastReadTime
                                                            )
                                                        }
                                                    }
                                                    try {
                                                        val cloudModified = cloudFileByPath[remotePath]?.modified ?: ""
                                                        cacheManager.save(merged.sha1, cacheKey, cloudModified, tempFile.length())
                                                    } catch (e: Exception) {
                                                        Log.e(TAG, "Error caching duplicate cloud mapping", e)
                                                    }
                                                } else {
                                                    var localFile = File(booksDirectory, originalName)
                                                    if (dupMatch == null && localFile.exists() && localFile.length() > 0L) {
                                                        val dotIdx = originalName.lastIndexOf('.')
                                                        val uniqueName = if (dotIdx > 0) {
                                                            "${originalName.substring(0, dotIdx)}_${finalSha1.take(6)}${originalName.substring(dotIdx)}"
                                                        } else {
                                                            "${originalName}_${finalSha1.take(6)}"
                                                        }
                                                        localFile = File(booksDirectory, uniqueName)
                                                    }
                                                    tempFile.copyTo(localFile, overwrite = true)

                                                    val newBook = candidateBook.copy(filePath = localFile.absolutePath)
                                                    val savedBookRaw = if (dupMatch != null) {
                                                        val merged = BookDeduplicator.mergeDuplicate(dupMatch.existing, newBook)
                                                        bookDao.updateBook(merged)
                                                        downloadDedupIndex.addOrUpdate(merged)
                                                        merged
                                                    } else {
                                                        bookDao.insertBook(newBook)
                                                        downloadDedupIndex.addOrUpdate(newBook)
                                                        newBook
                                                    }
                                                    val savedBookMeta = BookMetadataSyncStore.applyCachedOverrideOnBookReady(
                                                        context = context,
                                                        book = savedBookRaw,
                                                        backend = backend,
                                                        profileFolder = backend.normalizePath("$syncFolder/Profile"),
                                                        bookDao = bookDao
                                                    )
                                                    val savedBook = LibraryFlagsSyncStore.applyCachedFlagsOnBookReady(
                                                        context = context,
                                                        book = savedBookMeta,
                                                        bookDao = bookDao
                                                    )
                                                    if (savedBook != savedBookRaw) {
                                                        downloadDedupIndex.addOrUpdate(savedBook)
                                                    }
                                                    val savedSha1 = savedBook.sha1
                                                    downloadedCount.incrementAndGet()
                                                    if (cloudProgress != null && cloudProgress.history.isNotEmpty()) {
                                                        PositionHistoryManager.mergeWithCloudHistory(
                                                            context,
                                                            savedSha1,
                                                            cloudProgress.history
                                                        )
                                                    }
                                                    if (resolvedCloud != null) {
                                                        if (!cloudProgress?.anchorSnippet.isNullOrBlank()) {
                                                            ReadingPositionAnchorHelper.saveLastAnchorSnippet(
                                                                context,
                                                                savedSha1,
                                                                cloudProgress!!.anchorSnippet
                                                            )
                                                        }
                                                        readerPrefs.edit()
                                                            .putInt("book_page_$savedSha1", resolvedCloud.pageIndex)
                                                            .putInt("book_char_offset_$savedSha1", resolvedCloud.charOffset)
                                                            .putLong("book_last_timestamp_$savedSha1", resolvedCloud.lastReadTime)
                                                            .apply()
                                                        safeProgressManager.saveProgressWithTimestamp(
                                                            bookId = savedSha1,
                                                            pageIndex = resolvedCloud.pageIndex,
                                                            totalPages = 0,
                                                            textOffset = resolvedCloud.charOffset,
                                                            timestamp = resolvedCloud.lastReadTime
                                                        )
                                                    }
                                                    try {
                                                        val cloudModified = cloudFileByPath[remotePath]?.modified ?: ""
                                                        cacheManager.save(savedSha1, cacheKey, cloudModified, tempFile.length())
                                                    } catch (e: Exception) {
                                                        Log.e(TAG, "Error caching after download", e)
                                                    }
                                                }
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            Log.e(TAG, "Exception creating or inserting BookEntity for $finalTitle", e)
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    downloadFailures.incrementAndGet()
                                    lastDownloadError.compareAndSet(null, e)
                                    SyncErrorHandler.logError("SyncOrchestrator Download ($providerLabel)", e, true)
                                } finally {
                                    try {
                                        if (tempFile.exists()) tempFile.delete()
                                    } catch (_: Exception) {
                                    }
                                    val processed = downloadProcessedCount.incrementAndGet()
                                    val currentDownloaded = priorDownloaded + downloadedCount.get()
                                    val currentUploaded = priorUploaded + uploadedCount.get()
                                    synchronized(progressTracker) {
                                        progressTracker.updateProgress(processed, toDownloadPaths.size, "Скачивание ($providerLabel): $processed из ${toDownloadPaths.size}")
                                        progressTracker.updateStats(
                                            toUpload = toUploadBooks.size,
                                            toDownload = toDownloadPaths.size,
                                            uploaded = currentUploaded,
                                            downloaded = currentDownloaded
                                        )
                                    }
                                }
                            }
                        }
                    }
                    jobs.awaitAll()
                }
            }

            checkCancellation()

            val failedDownloads = downloadFailures.get()
            val failedUploads = uploadFailures.get()
            val allDownloadsFailed = toDownloadPaths.isNotEmpty() && downloadedCount.get() == 0 && failedDownloads >= toDownloadPaths.size
            val allUploadsFailed = toUploadBooks.isNotEmpty() && uploadedCount.get() == 0 && failedUploads >= toUploadBooks.size
            if ((allDownloadsFailed && uploadedCount.get() == 0 && failedUploads == 0) ||
                (allUploadsFailed && downloadedCount.get() == 0 && failedDownloads == 0) ||
                (allDownloadsFailed && allUploadsFailed)
            ) {
                val cause = lastDownloadError.get() ?: lastUploadError.get()
                throw cause ?: java.io.IOException("Не удалось обменяться файлами с $providerLabel. Проверьте подключение и авторизацию.")
            }
            } else {
                Log.d(TAG, "[$providerLabel] Progress-and-notes-only mode active: skipping full book file transfers")
            }

            // Upload local reading progress to remote
            val updatedLocalBooks = try {
                bookDao.getBooksWithProgressSync()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to get local books for progress upload", e)
                emptyList()
            }

            val uploadCloudProgressIndex = BookReadingStatus.CloudProgressIndex(cloudProgressMap)
            val toUploadProgress = updatedLocalBooks.mapNotNull { localBook ->
                checkCancellation()
                if (localBook.sha1 in protectedLocalSha1s) return@mapNotNull null
                val fileName = localBook.filePath?.let { File(it).name } ?: "${localBook.title}.fb2"
                val syncKey = SyncKeyHelper.getSyncKey(fileName, localBook.sha1)
                if (syncKey.isEmpty()) return@mapNotNull null
                val cloudProgress = uploadCloudProgressIndex.findMatch(localBook, syncKey)
                if (cloudProgress == null && (syncKey in failedProgressKeys || localBook.sha1 in failedProgressKeys)) {
                    Log.w(TAG, "[$providerLabel] Skipping progress upload for '${localBook.title}': remote download failed earlier")
                    return@mapNotNull null
                }
                if (BookReadingStatus.shouldUploadLocalProgress(localBook, cloudProgress)) {
                    Triple(localBook, syncKey, "$syncKey.json")
                } else {
                    null
                }
            }

            val syncDeviceName = SyncSettingsManager.getDeviceDisplayName()

            if (toUploadProgress.isNotEmpty()) {
                checkCancellation()
                progressTracker.startStage("Отправка прогресса", toUploadProgress.size, "Отправка прогресса чтения ($providerLabel)...")
                val uploadProgressSemaphore = Semaphore(10)
                val progressUploadDone = java.util.concurrent.atomic.AtomicInteger(0)
                coroutineScope {
                    val progressUploadJobs = toUploadProgress.map { (localBook, syncKey, cloudProgressName) ->
                        async {
                            uploadProgressSemaphore.withPermit {
                                checkCancellation()
                                try {
                                    val anchorSnippet = ReadingPositionAnchorHelper.getLastAnchorSnippet(context, localBook.sha1)
                                    val history = PositionHistoryManager.getHistoryForBook(context, localBook.sha1)
                                    val payload = BookReadingStatus.buildCloudPayload(
                                        book = localBook,
                                        syncKey = syncKey,
                                        anchorSnippet = anchorSnippet,
                                        deviceId = syncDeviceId,
                                        deviceName = syncDeviceName,
                                        history = history
                                    )
                                    val json = progressAdapter.toJson(payload)
                                    val cleanPath = backend.normalizePath("$progressFolder/$cloudProgressName")
                                    var uploadedOk = backend.uploadJson(context, cleanPath, json)
                                    if (!uploadedOk && backend.hasNetworkConnection(context)) {
                                        kotlinx.coroutines.delay(400L)
                                        uploadedOk = backend.uploadJson(context, cleanPath, json)
                                    }
                                    if (uploadedOk) {
                                        cloudProgressMap[syncKey] = payload
                                        SyncSettingsManager.markProgressPushed(
                                            context,
                                            localBook.sha1,
                                            localBook.currentProgressChar,
                                            localBook.lastReadTime
                                        )
                                        SyncOutboxManager.markProgressUploaded(
                                            context,
                                            localBook.sha1,
                                            localBook.currentProgressChar,
                                            localBook.lastReadTime
                                        )
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Log.e(TAG, "[$providerLabel] Error uploading progress for '${localBook.title}'", e)
                                } finally {
                                    val done = progressUploadDone.incrementAndGet()
                                    synchronized(progressTracker) {
                                        progressTracker.updateProgress(
                                            done,
                                            toUploadProgress.size,
                                            "Отправка прогресса ($providerLabel): $done из ${toUploadProgress.size}"
                                        )
                                    }
                                }
                            }
                        }
                    }
                    progressUploadJobs.awaitAll()
                }
            }

            checkCancellation()

            // Push manifest sync_index.json
            try {
                val mergedMap = LinkedHashMap<String, BookProgressPayload>(cloudProgressMap)
                mergedMap.entries.removeAll { it.value.sha1 in deletedSha1s }
                val manifestIndex = BookReadingStatus.CloudProgressIndex(mergedMap)
                for (book in updatedLocalBooks) {
                    checkCancellation()
                    if (book.sha1 in protectedLocalSha1s) continue
                    if (!BookReadingStatus.hasStartedReading(book)) continue
                    val fileName = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
                    val syncKey = SyncKeyHelper.getSyncKey(fileName, book.sha1)
                    if (syncKey.isEmpty()) continue
                    val existing = mergedMap[syncKey] ?: manifestIndex.findMatch(book, syncKey)
                    if (existing == null && (syncKey in failedProgressKeys || book.sha1 in failedProgressKeys)) continue
                    if (BookReadingStatus.shouldUploadLocalProgress(book, existing)) {
                        val anchorSnippet = ReadingPositionAnchorHelper.getLastAnchorSnippet(context, book.sha1)
                        val history = PositionHistoryManager.getHistoryForBook(context, book.sha1)
                        mergedMap[syncKey] = BookReadingStatus.buildCloudPayload(
                            book = book,
                            syncKey = syncKey,
                            anchorSnippet = anchorSnippet,
                            deviceId = syncDeviceId,
                            deviceName = syncDeviceName,
                            history = history
                        )
                    }
                }
                val manifest = SyncManifestPayload(
                    version = 1,
                    lastUpdated = System.currentTimeMillis(),
                    items = mergedMap.values.toList(),
                    metaVersion = 2,
                    metaRevisions = updatedMetaRevisions,
                    profileUpdatedAt = profileSyncTimestamps.profileUpdatedAt,
                    libraryFlagsUpdatedAt = profileSyncTimestamps.libraryFlagsUpdatedAt,
                    ttsDictionaryUpdatedAt = profileSyncTimestamps.ttsDictionaryUpdatedAt,
                    readingStatsUpdatedAt = profileSyncTimestamps.readingStatsUpdatedAt,
                    bookMetadataUpdatedAt = profileSyncTimestamps.bookMetadataUpdatedAt
                )
                val manifestJson = manifestAdapter.toJson(manifest)
                backend.uploadJson(context, manifestPath, manifestJson)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "[$providerLabel] Failed pushing manifest", e)
            }

            backend.saveSyncTimestamp(context)

            val totalUploaded = priorUploaded + uploadedCount.get()
            val totalDownloaded = priorDownloaded + downloadedCount.get()

            if (finalizeUiState) {
                val finishMsg = if (progressAndNotesOnly) {
                    "Прогресс чтения и заметки ($providerLabel) синхронизированы!"
                } else {
                    "Синхронизация завершена! Загружено: $totalUploaded, скачано: $totalDownloaded"
                }
                progressTracker.finishStage("Завершено", finishMsg)
                progressTracker.showFinalNotification("Синхронизация завершена", finishMsg, true)

                YandexSyncState.update {
                    it.copy(
                        isRunning = false,
                        stage = YandexSyncState.Stage.COMPLETED,
                        statusText = finishMsg,
                        finished = true,
                        success = true,
                        downloadedCount = totalDownloaded,
                        uploadedCount = totalUploaded,
                        providerTitle = providerLabel
                    )
                }
            }

            return SyncRunStats(uploadedCount = totalUploaded, downloadedCount = totalDownloaded)
        } catch (e: kotlinx.coroutines.CancellationException) {
            Log.d(TAG, "[$providerLabel] Sync orchestrator cancelled")
            if (finalizeUiState) {
                progressTracker.finishStage("Отмена", "Синхронизация отменена пользователем")
                progressTracker.showFinalNotification("Синхронизация отменена", "Операция была отменена пользователем.", false)
                YandexSyncState.update {
                    it.copy(
                        isRunning = false,
                        stage = YandexSyncState.Stage.IDLE,
                        statusText = "Синхронизация отменена",
                        finished = true,
                        success = false,
                        error = "Синхронизация отменена"
                    )
                }
            }
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "[$providerLabel] Sync orchestrator fatal failure", t)
            if (finalizeUiState) {
                val errorMsg = SyncErrorHandler.getUserFriendlyMessage(t)
                progressTracker.finishStage("Ошибка", errorMsg)
                progressTracker.showFinalNotification("Синхронизация прервана", errorMsg, false)

                YandexSyncState.update {
                    it.copy(
                        isRunning = false,
                        stage = YandexSyncState.Stage.ERROR,
                        statusText = errorMsg,
                        finished = true,
                        success = false,
                        error = errorMsg
                    )
                }
            }
            throw t
        }
    }

    private fun parseTimestamp(dateStr: String?): Long {
        if (dateStr.isNullOrBlank()) return 0L
        dateStr.toLongOrNull()?.let { return it }

        val isoPatterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (pattern in isoPatterns) {
            try {
                val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
                sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
                val parsed = sdf.parse(dateStr)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }

        // RFC 1123 HTTP-date used by WebDAV getlastmodified (e.g. "Thu, 10 Dec 2026 12:00:00 GMT")
        val rfcPatterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy"
        )
        for (pattern in rfcPatterns) {
            try {
                val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
                sdf.timeZone = java.util.TimeZone.getTimeZone("GMT")
                val parsed = sdf.parse(dateStr)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }

    private fun getLocalBooksDirectory(): File {
        val customUriStr = SyncSettingsManager.getDownloadFolderUri(context)
        if (customUriStr != null) {
            try {
                val uri = android.net.Uri.parse(customUriStr)
                val path = SyncSettingsManager.resolveUriToPath(context, uri)
                if (path != null) {
                    val customDir = File(path)
                    if (!customDir.exists()) customDir.mkdirs()
                    if (customDir.exists() && customDir.canWrite()) return customDir
                }
            } catch (e: Exception) {
                Log.w(TAG, "Cannot write to custom folder: ${e.message}")
            }
        }

        val externalBooksDir = File(Environment.getExternalStorageDirectory(), "Books")
        try {
            if (!externalBooksDir.exists()) externalBooksDir.mkdirs()
            if (externalBooksDir.exists() && externalBooksDir.canWrite()) return externalBooksDir
        } catch (e: Exception) {
            Log.w(TAG, "Cannot write to public Books folder: ${e.message}")
        }

        val extFilesDir = context.getExternalFilesDir("Books")
        if (extFilesDir != null && (extFilesDir.exists() || extFilesDir.mkdirs())) {
            return extFilesDir
        }

        val internalBooksDir = File(context.filesDir, "books")
        if (!internalBooksDir.exists()) internalBooksDir.mkdirs()
        return internalBooksDir
    }

    private fun isFb2OrFb3ZipCompatible(cloudName: String, localName: String): Boolean {
        val cLower = cloudName.lowercase(java.util.Locale.ROOT)
        val lLower = localName.lowercase(java.util.Locale.ROOT)
        if (cLower == lLower) return true

        val cFb2Base = when {
            cLower.endsWith(".fb2.zip") -> cLower.removeSuffix(".fb2.zip")
            cLower.endsWith(".fb2") -> cLower.removeSuffix(".fb2")
            else -> null
        }
        val lFb2Base = when {
            lLower.endsWith(".fb2.zip") -> lLower.removeSuffix(".fb2.zip")
            lLower.endsWith(".fb2") -> lLower.removeSuffix(".fb2")
            else -> null
        }
        if (cFb2Base != null && lFb2Base != null && cFb2Base == lFb2Base) {
            return true
        }

        val cFb3Base = when {
            cLower.endsWith(".fb3.zip") -> cLower.removeSuffix(".fb3.zip")
            cLower.endsWith(".fb3") -> cLower.removeSuffix(".fb3")
            else -> null
        }
        val lFb3Base = when {
            lLower.endsWith(".fb3.zip") -> lLower.removeSuffix(".fb3.zip")
            lLower.endsWith(".fb3") -> lLower.removeSuffix(".fb3")
            else -> null
        }
        if (cFb3Base != null && lFb3Base != null && cFb3Base == lFb3Base) {
            return true
        }

        return false
    }

    private fun getRandomGradientStartColor(): String {
        val colors = listOf("#E0A96D", "#D4A373", "#CCA43B", "#C5A880", "#B5838D", "#E5989B")
        return colors.random()
    }

    private fun getRandomGradientEndColor(): String {
        val colors = listOf("#201A15", "#432818", "#3D348B", "#6F4E37", "#582F0E", "#6A4C93")
        return colors.random()
    }
}
