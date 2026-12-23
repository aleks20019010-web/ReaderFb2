package com.nightread.app.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

enum class SyncProvider(val id: String) {
    YANDEX_DISK("yandex"),
    KARADAV("karadav");

    companion object {
        fun fromId(id: String?): SyncProvider {
            return values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: YANDEX_DISK
        }
    }
}

sealed class CloudTextResult {
    data class Found(val text: String) : CloudTextResult()
    object NotFound : CloudTextResult()
    data class Error(val error: Throwable) : CloudTextResult()
}

interface SyncBackend {
    val provider: SyncProvider
    val displayName: String

    fun isConfigured(context: Context): Boolean
    fun hasNetworkConnection(context: Context): Boolean
    fun normalizePath(path: String): String
    fun cachePathKey(remotePath: String): String

    fun getSyncFolder(context: Context): String
    fun setSyncFolder(context: Context, folder: String)
    suspend fun resolveSyncFolder(context: Context): String

    suspend fun ensureDirectory(context: Context, path: String): Boolean
    suspend fun listFiles(context: Context, folderPath: String): List<ResourceItem>
    suspend fun listFolders(context: Context, folderPath: String = "/", throwOnError: Boolean = false): List<ResourceItem>

    suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean
    suspend fun uploadFile(
        context: Context,
        localFile: File,
        remotePath: String,
        onProgress: ((bytesWritten: Long, totalBytes: Long) -> Unit)? = null
    ): Boolean

    suspend fun deleteFile(context: Context, remotePath: String): Boolean
    suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem?

    suspend fun downloadText(context: Context, remotePath: String): String?
    suspend fun downloadTextDetailed(context: Context, remotePath: String): CloudTextResult {
        return try {
            val text = downloadText(context, remotePath)
            if (text != null) CloudTextResult.Found(text) else CloudTextResult.NotFound
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CloudTextResult.Error(e)
        }
    }
    suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean

    fun saveSyncTimestamp(context: Context)
    fun getLastSyncTimestamp(context: Context): Long
}

class YandexSyncBackend(private val context: Context) : SyncBackend {
    override val provider: SyncProvider = SyncProvider.YANDEX_DISK
    override val displayName: String = "Яндекс Диск"
    private val cloudFileService = CloudFileService(context)

    override fun isConfigured(context: Context): Boolean = YandexDiskManager.isAuthorized(context)

    override fun hasNetworkConnection(context: Context): Boolean = SyncNetworkChecker(context).isConnected()

    override fun normalizePath(path: String): String = YandexDiskManager.normalizePath(path)

    override fun cachePathKey(remotePath: String): String = normalizePath(remotePath)

    override fun getSyncFolder(context: Context): String = YandexDiskManager.getSyncFolder(context)

    override fun setSyncFolder(context: Context, folder: String) {
        YandexDiskManager.setSyncFolder(context, folder)
    }

    override suspend fun resolveSyncFolder(context: Context): String {
        val raw = getSyncFolder(context)
        val resolved = try {
            YandexDiskManager.resolveCaseInsensitivePath(context, raw)
        } catch (e: CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 401) throw e
            raw
        } catch (_: Exception) {
            raw
        }
        if (resolved != raw) {
            setSyncFolder(context, resolved)
        }
        return resolved
    }

    override suspend fun ensureDirectory(context: Context, path: String): Boolean {
        val token = YandexDiskManager.getToken(context)
            ?: throw java.io.IOException("Ошибка авторизации Яндекс Диска: отсутствует токен")
        val authHeader = "OAuth $token"
        val cleanPath = normalizePath(path)
        if (cleanPath == "/") return true

        val segments = cleanPath.split('/').filter { it.isNotEmpty() }
        var current = ""
        for (segment in segments) {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) {
                throw CancellationException("Синхронизация отменена")
            }
            current += "/$segment"
            try {
                val resp = YandexDiskManager.api.createDirectory(authHeader, current)
                if (resp.code() == 401) {
                    YandexDiskManager.clearToken(context)
                    throw retrofit2.HttpException(resp)
                }
                if (resp.code() == 409) {
                    // 409 Conflict can mean either "already exists" or "parent/conflict issue"
                    val meta = YandexDiskManager.api.getResource(authHeader, current, limit = 1, fields = "type")
                    if (meta.type != "dir") {
                        throw java.io.IOException("Путь $current на Яндекс Диске не является папкой")
                    }
                } else if (!resp.isSuccessful) {
                    throw retrofit2.HttpException(resp)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401) YandexDiskManager.clearToken(context)
                throw e
            }
        }
        return true
    }

    override suspend fun listFiles(context: Context, folderPath: String): List<ResourceItem> {
        val token = YandexDiskManager.getToken(context)
            ?: throw IllegalStateException("Ошибка авторизации Яндекс Диска: отсутствует токен")
        return YandexDiskManager.getAllFilesFromFolder(
            context = context,
            authHeader = "OAuth $token",
            path = normalizePath(folderPath),
            throwOnError = true
        )
    }

    override suspend fun listFolders(context: Context, folderPath: String, throwOnError: Boolean): List<ResourceItem> {
        return YandexDiskManager.getFolders(context, normalizePath(folderPath), throwOnError = throwOnError)
    }

    override suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean {
        return cloudFileService.downloadFile(normalizePath(remotePath), destinationFile)
    }

    override suspend fun uploadFile(
        context: Context,
        localFile: File,
        remotePath: String,
        onProgress: ((bytesWritten: Long, totalBytes: Long) -> Unit)?
    ): Boolean {
        return cloudFileService.uploadFile(localFile, normalizePath(remotePath), onProgress)
    }

    override suspend fun deleteFile(context: Context, remotePath: String): Boolean {
        return cloudFileService.deleteFile(normalizePath(remotePath))
    }

    override suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? {
        val token = YandexDiskManager.getToken(context) ?: return null
        return try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val clean = normalizePath(remotePath)
            val meta = YandexDiskManager.api.getResource("OAuth $token", clean, limit = 1)
            ResourceItem(
                name = meta.name ?: java.io.File(clean).name,
                type = meta.type ?: "file",
                path = meta.path ?: clean,
                size = meta.size,
                modified = meta.modified
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun downloadTextDetailed(context: Context, remotePath: String): CloudTextResult {
        val token = YandexDiskManager.getToken(context)
            ?: return CloudTextResult.Error(java.io.IOException("Ошибка авторизации Яндекс Диска: отсутствует токен"))
        return try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val clean = normalizePath(remotePath)
            val link = YandexDiskManager.api.getDownloadLink("OAuth $token", clean)
            val text = YandexDiskManager.api.downloadFile(link.href).string()
            CloudTextResult.Found(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 404) {
                CloudTextResult.NotFound
            } else {
                if (e.code() == 401) YandexDiskManager.clearToken(context)
                CloudTextResult.Error(e)
            }
        } catch (e: Exception) {
            CloudTextResult.Error(e)
        }
    }

    override suspend fun downloadText(context: Context, remotePath: String): String? {
        return when (val res = downloadTextDetailed(context, remotePath)) {
            is CloudTextResult.Found -> res.text
            else -> null
        }
    }

    override suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean {
        val token = YandexDiskManager.getToken(context) ?: return false
        val authHeader = "OAuth $token"
        val cleanPath = normalizePath(remotePath)
        return try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val link = try {
                YandexDiskManager.api.getUploadLink(authHeader, cleanPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401) {
                    YandexDiskManager.clearToken(context)
                    return false
                }
                if (e.code() == 404 || e.code() == 409) {
                    val syncFolder = getSyncFolder(context)
                    ensureDirectory(context, syncFolder)
                    ensureDirectory(context, "$syncFolder/Progress")
                    YandexDiskManager.api.getUploadLink(authHeader, cleanPath)
                } else {
                    throw e
                }
            }
            val resp = YandexDiskManager.api.uploadFile(
                link.href,
                json.toByteArray(StandardCharsets.UTF_8).toRequestBody("application/json".toMediaType())
            )
            if (resp.code() == 401) YandexDiskManager.clearToken(context)
            resp.isSuccessful
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override fun saveSyncTimestamp(context: Context) {
        YandexDiskManager.saveSyncTimestamp(context)
    }

    override fun getLastSyncTimestamp(context: Context): Long {
        return YandexDiskManager.getLastSyncTimestamp(context)
    }
}

class KaraDavSyncBackend(private val context: Context) : SyncBackend {
    override val provider: SyncProvider = SyncProvider.KARADAV
    override val displayName: String = "KaraDAV"

    override fun isConfigured(context: Context): Boolean = KaraDavManager.isConfigured(context)

    override fun hasNetworkConnection(context: Context): Boolean =
        SyncNetworkChecker(context).isLocalOrInternetConnected()

    override fun normalizePath(path: String): String = KaraDavManager.normalizePath(path)

    override fun cachePathKey(remotePath: String): String = "karadav:${normalizePath(remotePath)}"

    override fun getSyncFolder(context: Context): String = KaraDavManager.getSyncFolder(context)

    override fun setSyncFolder(context: Context, folder: String) {
        KaraDavManager.setSyncFolder(context, folder)
    }

    override suspend fun resolveSyncFolder(context: Context): String = normalizePath(getSyncFolder(context))

    override suspend fun ensureDirectory(context: Context, path: String): Boolean {
        return KaraDavManager.ensureDirectory(context, normalizePath(path))
    }

    override suspend fun listFiles(context: Context, folderPath: String): List<ResourceItem> {
        return KaraDavManager.listFiles(context, normalizePath(folderPath))
    }

    override suspend fun listFolders(context: Context, folderPath: String, throwOnError: Boolean): List<ResourceItem> {
        return KaraDavManager.listFolders(context, normalizePath(folderPath), throwOnError = throwOnError)
    }

    override suspend fun downloadFile(context: Context, remotePath: String, destinationFile: File): Boolean {
        return KaraDavManager.downloadFile(context, normalizePath(remotePath), destinationFile)
    }

    override suspend fun uploadFile(
        context: Context,
        localFile: File,
        remotePath: String,
        onProgress: ((bytesWritten: Long, totalBytes: Long) -> Unit)?
    ): Boolean {
        return KaraDavManager.uploadFile(context, localFile, normalizePath(remotePath), onProgress)
    }

    override suspend fun deleteFile(context: Context, remotePath: String): Boolean {
        return KaraDavManager.deleteFile(context, normalizePath(remotePath))
    }

    override suspend fun getFileMetadata(context: Context, remotePath: String): ResourceItem? {
        return KaraDavManager.getFileMetadata(context, normalizePath(remotePath))
    }

    override suspend fun downloadTextDetailed(context: Context, remotePath: String): CloudTextResult {
        return KaraDavManager.downloadTextDetailed(context, normalizePath(remotePath))
    }

    override suspend fun downloadText(context: Context, remotePath: String): String? {
        return KaraDavManager.downloadText(context, normalizePath(remotePath))
    }

    override suspend fun uploadJson(context: Context, remotePath: String, json: String): Boolean {
        return KaraDavManager.uploadJson(context, normalizePath(remotePath), json)
    }

    override fun saveSyncTimestamp(context: Context) {
        KaraDavManager.saveSyncTimestamp(context)
    }

    override fun getLastSyncTimestamp(context: Context): Long {
        return KaraDavManager.getLastSyncTimestamp(context)
    }
}

object SyncBackendFactory {
    fun create(context: Context, provider: SyncProvider): SyncBackend {
        val appCtx = context.applicationContext
        return when (provider) {
            SyncProvider.YANDEX_DISK -> YandexSyncBackend(appCtx)
            SyncProvider.KARADAV -> KaraDavSyncBackend(appCtx)
        }
    }

    fun getConfiguredBackends(context: Context): List<SyncBackend> {
        val appCtx = context.applicationContext
        val list = mutableListOf<SyncBackend>()
        if (YandexDiskManager.isAuthorized(appCtx)) {
            list.add(YandexSyncBackend(appCtx))
        }
        if (KaraDavManager.isConfigured(appCtx)) {
            list.add(KaraDavSyncBackend(appCtx))
        }
        return list
    }

    fun getLastSyncTimestampAcrossProviders(context: Context): Long {
        return maxOf(
            YandexDiskManager.getLastSyncTimestamp(context),
            KaraDavManager.getLastSyncTimestamp(context)
        )
    }
}

/**
 * Единый helper для отправки и загрузки прогресса чтения на все настроенные провайдеры
 * (Яндекс Диск и/или KaraDAV).
 */
object CloudProgressSyncHelper {
    private const val TAG = "CloudProgressSyncHelper"

    suspend fun pushProgressToConfiguredBackends(
        context: Context,
        sha1: String,
        progressChar: Int,
        respectGlobalCancel: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        val backends = SyncBackendFactory.getConfiguredBackends(context)
        if (backends.isEmpty()) return@withContext false

        val database = AppDatabase.getDatabase(context)
        val book = database.bookDao().getBookBySha1(sha1) ?: return@withContext false
        val effectiveChar = maxOf(progressChar, book.currentProgressChar)
        if (effectiveChar <= 0 && book.currentPageIndex <= 0) {
            Log.d(TAG, "Skipping progress push for unstarted book $sha1")
            return@withContext false
        }

        val fileName = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
        val syncKey = SyncKeyHelper.getSyncKey(fileName, sha1)
        val payload = BookReadingStatus.buildCloudPayload(book, syncKey, overrideCharOffset = effectiveChar)
        val progressAdapter = YandexDiskManager.moshi.adapter(BookProgressPayload::class.java)
        val json = progressAdapter.toJson(payload)

        var anySucceeded = false
        var lastError: Exception? = null

        for (backend in backends) {
            currentCoroutineContext().ensureActive()
            if (respectGlobalCancel && SyncCancellationManager.isCancelled()) {
                throw CancellationException("Синхронизация отменена")
            }
            if (!backend.hasNetworkConnection(context)) {
                Log.d(TAG, "Skipping progress push to ${backend.displayName}: no network")
                continue
            }
            try {
                val folder = backend.resolveSyncFolder(context)
                val progressPath = backend.normalizePath("$folder/Progress/$syncKey.json")
                if (!backend.uploadJson(context, progressPath, json)) {
                    backend.ensureDirectory(context, folder)
                    backend.ensureDirectory(context, "$folder/Progress")
                    if (backend.uploadJson(context, progressPath, json)) {
                        anySucceeded = true
                        Log.d(TAG, "Pushed progress to ${backend.displayName} for $syncKey (${payload.progress}%)")
                    }
                } else {
                    anySucceeded = true
                    Log.d(TAG, "Pushed progress to ${backend.displayName} for $syncKey (${payload.progress}%)")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed pushing progress to ${backend.displayName}: ${e.message}")
                lastError = e
            }
        }

        if (!anySucceeded && lastError != null) {
            throw lastError
        }
        anySucceeded
    }

    data class CloudBookProgressCheck(
        val backendName: String,
        val resolved: BookReadingStatus.ResolvedProgress,
        val cloudPercent: Int,
        val localPercent: Int
    )

    /**
     * Lightweight single-book check against configured cloud backends (Yandex Disk / KaraDAV).
     * Returns the freshest cloud progress candidate if it is meaningfully newer than local state.
     */
    suspend fun fetchFresherProgressForBook(
        context: Context,
        sha1: String
    ): CloudBookProgressCheck? = withContext(Dispatchers.IO) {
        if (sha1.isBlank() || SyncSettingsManager.isSyncing(context)) return@withContext null
        val backends = SyncBackendFactory.getConfiguredBackends(context)
        if (backends.isEmpty()) return@withContext null

        val database = AppDatabase.getDatabase(context)
        val localBook = database.bookDao().getBookBySha1(sha1) ?: return@withContext null
        val fileName = localBook.filePath?.let { File(it).name } ?: "${localBook.title}.fb2"
        val syncKey = SyncKeyHelper.getSyncKey(fileName, sha1)
        val progressAdapter = YandexDiskManager.moshi.adapter(BookProgressPayload::class.java)

        var bestBackendName: String? = null
        var bestResolved: BookReadingStatus.ResolvedProgress? = null

        for (backend in backends) {
            currentCoroutineContext().ensureActive()
            if (!backend.hasNetworkConnection(context)) continue
            try {
                val folder = backend.resolveSyncFolder(context)
                val progressPath = backend.normalizePath("$folder/Progress/$syncKey.json")
                val rawJson = backend.downloadText(context, progressPath)
                if (rawJson.isNullOrBlank()) continue
                val payload = progressAdapter.fromJson(rawJson) ?: continue
                val resolved = BookReadingStatus.resolveIncomingCloudProgress(localBook, payload) ?: continue

                if (bestResolved == null ||
                    resolved.lastReadTime > bestResolved.lastReadTime ||
                    (resolved.lastReadTime == bestResolved.lastReadTime && resolved.charOffset > bestResolved.charOffset)
                ) {
                    bestResolved = resolved
                    bestBackendName = backend.displayName
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Quick progress check failed on ${backend.displayName}: ${e.message}")
            }
        }

        val finalResolved = bestResolved ?: return@withContext null
        val finalBackend = bestBackendName ?: return@withContext null

        val localFinished = BookReadingStatus.isFinished(localBook)
        val cloudFinished = finalResolved.totalChars > 0 &&
            (finalResolved.charOffset.toFloat() * 100f / finalResolved.totalChars.toFloat()) >= BookReadingStatus.FINISHED_THRESHOLD_PERCENT
        val offsetDiff = kotlin.math.abs(finalResolved.charOffset - localBook.currentProgressChar)
        if (!cloudFinished || localFinished) {
            if (offsetDiff < 200) return@withContext null
        }

        val localPercent = BookReadingStatus.displayProgressPercent(localBook)
        val cloudPercent = if (cloudFinished) {
            100
        } else if (finalResolved.totalChars > 0 && finalResolved.charOffset > 0) {
            ((finalResolved.charOffset.toDouble() * 100.0) / finalResolved.totalChars.toDouble())
                .toInt()
                .coerceIn(1, 99)
        } else {
            localPercent
        }

        CloudBookProgressCheck(
            backendName = finalBackend,
            resolved = finalResolved,
            cloudPercent = cloudPercent,
            localPercent = localPercent
        )
    }

    suspend fun downloadProgressFromBackend(
        context: Context,
        backend: SyncBackend
    ) = withContext(Dispatchers.IO) {
        if (!backend.isConfigured(context) || !backend.hasNetworkConnection(context)) return@withContext
        try {
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
            val database = AppDatabase.getDatabase(context)
            val syncFolder = backend.resolveSyncFolder(context)
            val progressFolder = "$syncFolder/Progress"

            val progressAdapter = YandexDiskManager.moshi.adapter(BookProgressPayload::class.java)
            val manifestAdapter = YandexDiskManager.moshi.adapter(SyncManifestPayload::class.java)
            val cloudProgressMap = ConcurrentHashMap<String, BookProgressPayload>()

            val cloudManifest = try {
                val manifestStr = backend.downloadText(context, backend.normalizePath("$syncFolder/sync_index.json"))
                if (!manifestStr.isNullOrBlank()) manifestAdapter.fromJson(manifestStr) else null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

            val hasManifest = cloudManifest != null && cloudManifest.items.isNotEmpty()
            if (hasManifest && cloudManifest != null) {
                for (entry in cloudManifest.items) {
                    val existing = cloudProgressMap[entry.sha1]
                    if (existing == null || entry.lastReadTime >= existing.lastReadTime) {
                        cloudProgressMap[entry.sha1] = entry
                    }
                }
            }

            val progressItems = try {
                backend.listFiles(context, progressFolder)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }

            val manifestCutoff = if (hasManifest && cloudManifest != null) cloudManifest.lastUpdated - 60_000L else 0L
            val itemsToFetch = progressItems.filter { item ->
                if (!item.name.endsWith(".json", ignoreCase = true)) return@filter false
                if (!hasManifest) return@filter true
                val keyFromName = item.name.removeSuffix(".json")
                val modifiedMs = parseRemoteTimestamp(item.modified)
                !cloudProgressMap.containsKey(keyFromName) || modifiedMs == 0L || modifiedMs > manifestCutoff
            }

            if (itemsToFetch.isNotEmpty()) {
                val semaphore = Semaphore(6)
                coroutineScope {
                    itemsToFetch.map { item ->
                        async {
                            semaphore.withPermit {
                                currentCoroutineContext().ensureActive()
                                if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                                try {
                                    val cleanPath = backend.normalizePath(item.path.ifBlank { "$progressFolder/${item.name}" })
                                    val jsonStr = backend.downloadText(context, cleanPath)
                                    if (!jsonStr.isNullOrBlank()) {
                                        val cloudProgress = progressAdapter.fromJson(jsonStr)
                                        if (cloudProgress != null) {
                                            cloudProgressMap.merge(cloudProgress.sha1, cloudProgress) { old, incoming ->
                                                if (incoming.lastReadTime >= old.lastReadTime) incoming else old
                                            }
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Log.w(TAG, "Error downloading progress file ${item.name} from ${backend.displayName}: ${e.message}")
                                }
                            }
                        }
                    }.awaitAll()
                }
            }

            if (cloudProgressMap.isEmpty()) return@withContext

            val allBooks = database.bookDao().getAllBooksSync()
            if (allBooks.isEmpty()) return@withContext

            val deletedSha1s = try {
                database.deletedBookDao().getAllDeletedSha1s().toHashSet()
            } catch (_: Exception) {
                emptySet()
            }
            val localBooksList = allBooks.toMutableList()
            val localBooksByKey = HashMap<String, BookEntity>(allBooks.size)
            val localBooksBySha1 = HashMap<String, BookEntity>(allBooks.size)
            val localIndexBySha1 = HashMap<String, Int>(allBooks.size)
            for ((idx, b) in localBooksList.withIndex()) {
                val fn = b.filePath?.let { p -> File(p).name } ?: "${b.title}.fb2"
                val key = SyncKeyHelper.getSyncKey(fn, b.sha1)
                if (key.isNotEmpty()) localBooksByKey[key] = b
                if (b.sha1.isNotEmpty()) {
                    localBooksBySha1[b.sha1] = b
                    localIndexBySha1[b.sha1] = idx
                }
            }
            val dedupIndex = BookDeduplicationIndex(localBooksList)

            val readerPrefs = context.getSharedPreferences("reader_prefs", Context.MODE_PRIVATE)
            val safeProgressManager = SafeProgressManager.getInstance(context)

            val orderedProgress = cloudProgressMap.values.sortedWith(
                compareByDescending<BookProgressPayload> { it.lastReadTime }
                    .thenByDescending { it.charOffset }
            )
            for (cloudProgress in orderedProgress) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                if (cloudProgress.sha1 in deletedSha1s) continue
                val localBook = BookReadingStatus.findMatchingLocalBook(
                    cloud = cloudProgress,
                    localBooks = localBooksList,
                    bySyncKey = localBooksByKey,
                    bySha1 = localBooksBySha1,
                    dedupIndex = dedupIndex
                )
                if (localBook != null) {
                    val resolved = BookReadingStatus.resolveIncomingCloudProgress(localBook, cloudProgress)
                    if (resolved != null) {
                        database.bookDao().updateProgressAndPage(
                            sha1 = localBook.sha1,
                            charOffset = resolved.charOffset,
                            pageIndex = resolved.pageIndex,
                            totalChars = resolved.totalChars,
                            timestamp = resolved.lastReadTime
                        )
                        val updatedBook = localBook.copy(
                            currentProgressChar = resolved.charOffset,
                            currentPageIndex = resolved.pageIndex,
                            totalCharacters = resolved.totalChars,
                            lastReadTime = resolved.lastReadTime
                        )
                        if (localBook.sha1.isNotEmpty()) {
                            localBooksBySha1[localBook.sha1] = updatedBook
                            localIndexBySha1[localBook.sha1]?.let { idx -> localBooksList[idx] = updatedBook }
                        }
                        val fn = updatedBook.filePath?.let { p -> File(p).name } ?: "${updatedBook.title}.fb2"
                        val syncKey = SyncKeyHelper.getSyncKey(fn, updatedBook.sha1)
                        if (syncKey.isNotEmpty()) localBooksByKey[syncKey] = updatedBook
                        dedupIndex.addOrUpdate(updatedBook)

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
                    }
                }
            }
            syncNotesWithBackend(context, backend, syncFolder)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed downloading progress from ${backend.displayName}: ${e.message}")
        }
    }

    suspend fun syncNotesWithBackend(
        context: Context,
        backend: SyncBackend,
        resolvedFolder: String? = null
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        if (!backend.isConfigured(context) || !backend.hasNetworkConnection(context)) return@withContext (0 to 0)
        currentCoroutineContext().ensureActive()
        if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")

        val notesSyncStartedAt = System.currentTimeMillis()
        val database = AppDatabase.getDatabase(context)
        val noteDao = database.noteDao()
        val allBooks = runCatching { database.bookDao().getAllBooksSync() }.getOrDefault(emptyList())
        val localBooksBySha1 = allBooks.associateBy { it.sha1 }
        val localBooksByTitle = allBooks
            .filter { it.title.isNotBlank() }
            .associateBy { it.title.trim().lowercase(java.util.Locale.ROOT) }

        val folder = resolvedFolder ?: backend.resolveSyncFolder(context)
        val notesPath = backend.normalizePath("$folder/sync_notes.json")
        val bundleAdapter = YandexDiskManager.moshi.adapter(SyncNotesBundlePayload::class.java)

        val remoteNotes = when (val result = backend.downloadTextDetailed(context, notesPath)) {
            is CloudTextResult.NotFound -> emptyList()
            is CloudTextResult.Error -> {
                Log.w(TAG, "Skipping notes sync with ${backend.displayName} due to download error: ${result.error.message}")
                return@withContext (0 to 0)
            }
            is CloudTextResult.Found -> {
                if (result.text.isBlank()) {
                    emptyList()
                } else {
                    try {
                        bundleAdapter.fromJson(result.text)?.notes.orEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Skipping notes sync with ${backend.displayName} due to corrupt remote JSON: ${e.message}")
                        return@withContext (0 to 0)
                    }
                }
            }
        }

        val localNotes = runCatching { noteDao.getAllNotesSync() }.getOrDefault(emptyList())
        val deletedKeys = NoteManager.getDeletedKeys(context)

        val localKeys = localNotes.mapTo(HashSet()) {
            NoteManager.buildSyncKey(it.bookTitle, it.charOffset, it.selectedText, it.noteText)
        }

        val toInsert = mutableListOf<NoteEntity>()
        val survivingRemoteNotes = mutableListOf<NoteSyncPayload>()
        var prunedRemoteCount = 0

        for (remote in remoteNotes) {
            val k = NoteManager.buildSyncKey(remote.bookTitle, remote.charOffset, remote.selectedText, remote.noteText)
            if (k in deletedKeys && k !in localKeys) {
                prunedRemoteCount++
                continue
            }
            survivingRemoteNotes.add(remote)
            if (k !in localKeys) {
                val resolvedBookId = localBooksBySha1[remote.bookId]?.sha1
                    ?: localBooksByTitle[remote.bookTitle.trim().lowercase(java.util.Locale.ROOT)]?.sha1
                    ?: remote.bookId
                toInsert.add(
                    NoteEntity(
                        bookId = resolvedBookId,
                        bookTitle = remote.bookTitle,
                        selectedText = remote.selectedText,
                        noteText = remote.noteText,
                        charOffset = remote.charOffset,
                        timestamp = remote.timestamp,
                        locatorJson = remote.locatorJson,
                        color = remote.color
                    )
                )
                localKeys.add(k)
            }
        }
        if (toInsert.isNotEmpty()) {
            noteDao.insertNotes(toInsert)
        }

        val remoteKeys = survivingRemoteNotes.mapTo(HashSet()) {
            NoteManager.buildSyncKey(it.bookTitle, it.charOffset, it.selectedText, it.noteText)
        }
        val mergedPayloads = survivingRemoteNotes.toMutableList()
        var uploadedNewNotes = 0
        for (local in localNotes) {
            val k = NoteManager.buildSyncKey(local.bookTitle, local.charOffset, local.selectedText, local.noteText)
            if (k !in remoteKeys) {
                val matchedBook = localBooksBySha1[local.bookId]
                val fileName = matchedBook?.filePath?.let { File(it).name } ?: "${local.bookTitle}.fb2"
                val syncKey = SyncKeyHelper.getSyncKey(fileName, local.bookId)
                mergedPayloads.add(
                    NoteSyncPayload(
                        syncKey = syncKey,
                        bookId = local.bookId,
                        bookTitle = local.bookTitle,
                        selectedText = local.selectedText,
                        noteText = local.noteText,
                        charOffset = local.charOffset,
                        timestamp = local.timestamp,
                        locatorJson = local.locatorJson,
                        color = local.color
                    )
                )
                remoteKeys.add(k)
                uploadedNewNotes++
            }
        }

        if (uploadedNewNotes > 0 || prunedRemoteCount > 0) {
            backend.ensureDirectory(context, folder)
            val bundle = SyncNotesBundlePayload(
                version = 1,
                lastUpdated = System.currentTimeMillis(),
                notes = mergedPayloads
            )
            backend.uploadJson(context, notesPath, bundleAdapter.toJson(bundle))
        }
        SyncOutboxManager.markNotesSynced(context, notesSyncStartedAt)

        Log.d(TAG, "[${backend.displayName}] Notes synced: downloaded=${toInsert.size}, uploaded=$uploadedNewNotes, pruned=$prunedRemoteCount")
        toInsert.size to uploadedNewNotes
    }

    private fun parseRemoteTimestamp(dateStr: String?): Long {
        if (dateStr.isNullOrBlank()) return 0L
        dateStr.toLongOrNull()?.let { return it }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z"
        )
        for (pattern in patterns) {
            try {
                val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
                sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
                val parsed = sdf.parse(dateStr)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }
}
