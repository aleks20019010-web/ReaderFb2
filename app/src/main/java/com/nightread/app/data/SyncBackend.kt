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
    suspend fun listFilesFast(context: Context, folderPath: String): List<ResourceItem> = listFiles(context, folderPath)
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
                val resp = YandexDiskManager.profileApi.createDirectory(authHeader, current)
                if (resp.code() == 401) {
                    YandexDiskManager.clearToken(context)
                    throw retrofit2.HttpException(resp)
                }
                if (resp.code() == 409) {
                    // 409 Conflict indicates the directory already exists on Yandex Disk.
                    Log.d("YandexSyncBackend", "Directory already exists (HTTP 409): $current")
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

    override suspend fun listFilesFast(context: Context, folderPath: String): List<ResourceItem> {
        val token = YandexDiskManager.getToken(context)
            ?: throw IllegalStateException("Ошибка авторизации Яндекс Диска: отсутствует токен")
        return YandexDiskManager.getAllFilesFromFolder(
            context = context,
            authHeader = "OAuth $token",
            path = normalizePath(folderPath),
            throwOnError = true,
            fastMode = true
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
            val meta = YandexDiskManager.profileApi.getResource("OAuth $token", clean, limit = 1)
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
            val link = YandexDiskManager.profileApi.getDownloadLink("OAuth $token", clean)
            val text = YandexDiskManager.profileApi.downloadFile(link.href).use { it.string() }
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
                YandexDiskManager.profileApi.getUploadLink(authHeader, cleanPath)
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
                    val parentDir = cleanPath.substringBeforeLast('/', "")
                    if (parentDir.isNotBlank() && parentDir != "/" && parentDir != syncFolder) {
                        ensureDirectory(context, parentDir)
                    }
                    YandexDiskManager.profileApi.getUploadLink(authHeader, cleanPath)
                } else {
                    throw e
                }
            }
            val resp = YandexDiskManager.profileApi.uploadFile(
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

    override suspend fun listFilesFast(context: Context, folderPath: String): List<ResourceItem> {
        return KaraDavManager.listFiles(context, normalizePath(folderPath), fastMetadata = true)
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
    private const val TOMBSTONE_RETENTION_MS = 90L * 24L * 60L * 60L * 1000L
    private const val META_STEP_TIMEOUT_MS = 12_000L

    suspend fun pushProgressToConfiguredBackends(
        context: Context,
        sha1: String,
        progressChar: Int,
        respectGlobalCancel: Boolean = true,
        forceOverwriteRemote: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        val backends = SyncBackendFactory.getConfiguredBackends(context)
        if (backends.isEmpty()) return@withContext false

        val database = AppDatabase.getDatabase(context)
        val book = database.bookDao().getBookBySha1(sha1) ?: return@withContext false
        val effectiveChar = if (forceOverwriteRemote) {
            progressChar.coerceAtLeast(0)
        } else {
            maxOf(progressChar, book.currentProgressChar)
        }
        if (effectiveChar <= 0 && book.currentPageIndex <= 0) {
            Log.d(TAG, "Skipping progress push for unstarted book $sha1")
            return@withContext false
        }

        val myDeviceId = SyncSettingsManager.getDeviceId(context)
        val neverPushedHere = SyncSettingsManager.getLastPushedOffset(context, sha1) < 0
        val fileName = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
        val syncKey = SyncKeyHelper.getSyncKey(fileName, sha1)
        val anchorSnippet = ReadingPositionAnchorHelper.getLastAnchorSnippet(context, sha1).ifBlank {
            ReaderDocumentCache.getRawContent(sha1)
                ?.let { ReadingPositionAnchorHelper.extractSnippet(it, effectiveChar) }
                .orEmpty()
        }
        val history = PositionHistoryManager.getHistoryForBook(context, sha1)
        val effectiveBookForCheck = book.copy(currentProgressChar = effectiveChar)
        val payload = BookReadingStatus.buildCloudPayload(
            book = book,
            syncKey = syncKey,
            overrideCharOffset = effectiveChar,
            anchorSnippet = anchorSnippet,
            deviceId = myDeviceId,
            deviceName = SyncSettingsManager.getDeviceDisplayName(),
            history = history
        )
        val progressAdapter = YandexDiskManager.moshi.adapter(BookProgressPayload::class.java)
        val json = progressAdapter.toJson(payload)

        var anySucceeded = false
        var anyProtected = false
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

                // Protect existing further cloud progress from being silently overwritten after reinstall / on a new device.
                if (!forceOverwriteRemote) {
                    val existingRemote = try {
                        kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                            val existingJson = backend.downloadText(context, progressPath)
                            if (!existingJson.isNullOrBlank()) progressAdapter.fromJson(existingJson) else null
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (existingRemote != null && BookReadingStatus.isLocalFarBehindCloud(effectiveBookForCheck, existingRemote)) {
                        val isAnotherDevice = existingRemote.deviceId.isBlank() || existingRemote.deviceId != myDeviceId
                        val dismissed = SyncSettingsManager.isCloudConflictDismissed(
                            context,
                            sha1,
                            existingRemote.lastReadTime,
                            existingRemote.charOffset
                        )
                        if ((isAnotherDevice || neverPushedHere) && !dismissed) {
                            Log.w(
                                TAG,
                                "Skipping progress overwrite on ${backend.displayName} for $syncKey: local offset=$effectiveChar page=${book.currentPageIndex} is behind cloud offset=${existingRemote.charOffset} page=${existingRemote.page}"
                            )
                            PositionHistoryManager.savePendingCloudConflict(
                                context = context,
                                sha1 = sha1,
                                backendName = backend.displayName,
                                payload = existingRemote
                            )
                            anyProtected = true
                            continue
                        }
                    }
                }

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

        if (!anySucceeded && anyProtected) {
            // Avoid infinite WorkManager retries while preserving the pending conflict dialog for the user.
            return@withContext true
        }
        if (!anySucceeded && lastError != null) {
            throw lastError
        }
        anySucceeded
    }

    data class CloudBookProgressCheck(
        val backendName: String,
        val deviceName: String,
        val resolved: BookReadingStatus.ResolvedProgress?,
        val cloudOffset: Int,
        val cloudPage: Int,
        val cloudPercent: Int,
        val cloudTotalChars: Int,
        val cloudTimestamp: Long,
        val cloudAnchorSnippet: String,
        val localOffset: Int,
        val localPage: Int,
        val localPercent: Int,
        val localTimestamp: Long,
        val localAnchorSnippet: String,
        val isRegression: Boolean,
        val autoApply: Boolean,
        val history: List<ProgressHistoryPoint>,
        val alternateOptions: List<PositionHistoryManager.PendingCloudConflictOption> = emptyList()
    )

    private fun computeCloudPercent(localBook: BookEntity, payload: BookProgressPayload, fallbackPercent: Int): Int {
        val effectiveTotalChars = when {
            payload.totalChars > 0 -> payload.totalChars
            localBook.totalCharacters > 0 -> localBook.totalCharacters
            else -> maxOf(payload.charOffset, 1000)
        }
        return when {
            BookReadingStatus.isCloudFinished(payload) -> 100
            payload.progress > 0 -> payload.progress.coerceIn(1, 99)
            effectiveTotalChars > 0 && payload.charOffset > 0 ->
                ((payload.charOffset.toDouble() * 100.0) / effectiveTotalChars.toDouble()).toInt().coerceIn(1, 99)
            else -> fallbackPercent
        }
    }

    /**
     * Converts a stored PendingCloudConflict into a UI-ready BookEntity + CloudBookProgressCheck
     * so the user can resolve conflicts straight from the Sync screen.
     */
    suspend fun buildConflictCheckForPending(
        context: Context,
        pending: PositionHistoryManager.PendingCloudConflict
    ): Pair<BookEntity, CloudBookProgressCheck>? = withContext(Dispatchers.IO) {
        val database = AppDatabase.getDatabase(context)
        val localBook = database.bookDao().getBookBySha1(pending.sha1) ?: return@withContext null
        val localPercent = BookReadingStatus.displayProgressPercent(localBook)
        val localAnchorSnippet = ReadingPositionAnchorHelper.getLastAnchorSnippet(context, pending.sha1)
        val payload = BookProgressPayload(
            sha1 = pending.sha1,
            page = pending.page,
            charOffset = pending.charOffset,
            progress = pending.progress,
            lastReadTime = pending.lastReadTime,
            totalChars = pending.totalChars,
            anchorSnippet = pending.anchorSnippet,
            deviceName = pending.deviceName,
            history = pending.history
        )
        val isRegression = BookReadingStatus.isBackwardRegression(localBook, payload)
        val isLocalFarBehind = BookReadingStatus.isLocalFarBehindCloud(localBook, payload)
        val isMeaningful = BookReadingStatus.isMeaningfulDivergence(localBook, payload)
        val cloudPercent = computeCloudPercent(localBook, payload, localPercent)
        val filteredAlternates = pending.alternateOptions.filter { alt ->
            kotlin.math.abs(alt.progress - cloudPercent) >= BookReadingStatus.CONFLICT_THRESHOLD_PERCENT.toInt()
        }
        if (!isRegression && !isLocalFarBehind && !isMeaningful && filteredAlternates.isEmpty()) {
            return@withContext null
        }
        val resolved = if (!isRegression) BookReadingStatus.resolveIncomingCloudProgress(localBook, payload) else null
        val effectiveTotalChars = when {
            payload.totalChars > 0 -> payload.totalChars
            localBook.totalCharacters > 0 -> localBook.totalCharacters
            else -> maxOf(payload.charOffset, 1000)
        }
        localBook to CloudBookProgressCheck(
            backendName = pending.backendName,
            deviceName = pending.deviceName.ifBlank { "Другое устройство" },
            resolved = resolved,
            cloudOffset = pending.charOffset,
            cloudPage = pending.page,
            cloudPercent = cloudPercent,
            cloudTotalChars = effectiveTotalChars,
            cloudTimestamp = pending.lastReadTime,
            cloudAnchorSnippet = pending.anchorSnippet,
            localOffset = localBook.currentProgressChar,
            localPage = localBook.currentPageIndex,
            localPercent = localPercent,
            localTimestamp = localBook.lastReadTime,
            localAnchorSnippet = localAnchorSnippet,
            isRegression = isRegression,
            autoApply = false,
            history = PositionHistoryManager.getHistoryForBook(context, pending.sha1),
            alternateOptions = filteredAlternates
        )
    }

    /**
     * Lightweight single-book check against configured cloud backends (Yandex Disk / KaraDAV)
     * plus unresolved background conflicts. Also merges cloud position history ring buffer.
     */
    suspend fun inspectCloudProgressForBook(
        context: Context,
        sha1: String
    ): CloudBookProgressCheck? = withContext(Dispatchers.IO) {
        if (sha1.isBlank()) return@withContext null
        val database = AppDatabase.getDatabase(context)
        val localBook = database.bookDao().getBookBySha1(sha1) ?: return@withContext null
        val localHasProgress = BookReadingStatus.hasStartedReading(localBook)
        val myDeviceId = SyncSettingsManager.getDeviceId(context)
        val neverPushedHere = SyncSettingsManager.getLastPushedOffset(context, sha1) < 0
        val localAnchorSnippet = ReadingPositionAnchorHelper.getLastAnchorSnippet(context, sha1)
        val localPercent = BookReadingStatus.displayProgressPercent(localBook)

        val backends = if (SyncSettingsManager.isSyncing(context)) emptyList()
        else SyncBackendFactory.getConfiguredBackends(context)
        val fileName = localBook.filePath?.let { File(it).name } ?: "${localBook.title}.fb2"
        val syncKey = SyncKeyHelper.getSyncKey(fileName, sha1)
        val progressAdapter = YandexDiskManager.moshi.adapter(BookProgressPayload::class.java)
        val manifestAdapter = YandexDiskManager.moshi.adapter(SyncManifestPayload::class.java)

        val backendCandidates = LinkedHashMap<String, BookProgressPayload>()

        for (backend in backends) {
            currentCoroutineContext().ensureActive()
            if (!backend.hasNetworkConnection(context)) continue
            try {
                val folder = backend.resolveSyncFolder(context)
                val progressPath = backend.normalizePath("$folder/Progress/$syncKey.json")
                val rawJson = kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                    backend.downloadText(context, progressPath)
                }
                var payload = if (!rawJson.isNullOrBlank()) {
                    runCatching { progressAdapter.fromJson(rawJson) }.getOrNull()
                } else {
                    null
                }
                if (payload == null) {
                    val manifestPath = backend.normalizePath("$folder/sync_index.json")
                    val manifestJson = kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                        backend.downloadText(context, manifestPath)
                    }
                    val manifest = if (!manifestJson.isNullOrBlank()) {
                        runCatching { manifestAdapter.fromJson(manifestJson) }.getOrNull()
                    } else {
                        null
                    }
                    if (manifest != null && manifest.items.isNotEmpty()) {
                        val map = manifest.items.associateBy { it.sha1 }
                        payload = BookReadingStatus.findMatchingCloudProgress(localBook, map)
                    }
                }
                if (payload == null) continue
                if (payload.history.isNotEmpty()) {
                    PositionHistoryManager.mergeWithCloudHistory(context, sha1, payload.history)
                }
                if (!BookReadingStatus.isCloudPayloadNonZero(payload)) continue

                backendCandidates[backend.displayName] = payload
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Quick progress check failed on ${backend.displayName}: ${e.message}")
            }
        }

        val pendingConflict = PositionHistoryManager.getPendingCloudConflict(context, sha1)
        if (pendingConflict != null && pendingConflict.history.isNotEmpty()) {
            PositionHistoryManager.mergeWithCloudHistory(context, sha1, pendingConflict.history)
        }

        if (pendingConflict != null && !backendCandidates.containsKey(pendingConflict.backendName)) {
            backendCandidates[pendingConflict.backendName] = BookProgressPayload(
                sha1 = syncKey,
                page = pendingConflict.page,
                charOffset = pendingConflict.charOffset,
                progress = pendingConflict.progress,
                lastReadTime = pendingConflict.lastReadTime,
                totalChars = pendingConflict.totalChars,
                anchorSnippet = pendingConflict.anchorSnippet,
                deviceName = pendingConflict.deviceName,
                history = pendingConflict.history
            )
        }
        if (pendingConflict != null) {
            for (alt in pendingConflict.alternateOptions) {
                if (!backendCandidates.containsKey(alt.backendName)) {
                    backendCandidates[alt.backendName] = BookProgressPayload(
                        sha1 = syncKey,
                        page = alt.page,
                        charOffset = alt.charOffset,
                        progress = alt.progress,
                        lastReadTime = alt.lastReadTime,
                        totalChars = alt.totalChars,
                        anchorSnippet = alt.anchorSnippet,
                        deviceName = alt.deviceName
                    )
                }
            }
        }

        val sortedCandidates = backendCandidates.entries.sortedWith(
            compareByDescending<Map.Entry<String, BookProgressPayload>> { it.value.lastReadTime }
                .thenByDescending { it.value.charOffset }
        )
        val primaryEntry = sortedCandidates.firstOrNull() ?: return@withContext null
        val backendName = primaryEntry.key
        val candidate = primaryEntry.value

        val alternateOptions = sortedCandidates.drop(1)
            .filter { (_, other) ->
                val otherPct = computeCloudPercent(localBook, other, localPercent)
                val candPct = computeCloudPercent(localBook, candidate, localPercent)
                kotlin.math.abs(otherPct - candPct) >= BookReadingStatus.CONFLICT_THRESHOLD_PERCENT.toInt()
            }
            .map { (altBackend, altPayload) ->
                val altTotalChars = when {
                    altPayload.totalChars > 0 -> altPayload.totalChars
                    localBook.totalCharacters > 0 -> localBook.totalCharacters
                    else -> maxOf(altPayload.charOffset, 1000)
                }
                PositionHistoryManager.PendingCloudConflictOption(
                    backendName = altBackend,
                    charOffset = altPayload.charOffset,
                    page = altPayload.page,
                    progress = computeCloudPercent(localBook, altPayload, localPercent),
                    totalChars = altTotalChars,
                    lastReadTime = altPayload.lastReadTime,
                    anchorSnippet = altPayload.anchorSnippet,
                    deviceName = altPayload.deviceName.ifBlank { "Другое устройство" }
                )
            }

        if (!localHasProgress) {
            val resolved = BookReadingStatus.resolveIncomingCloudProgress(localBook, candidate) ?: return@withContext null
            val cloudPercent = if (BookReadingStatus.isCloudFinished(candidate)) 100
            else candidate.progress.coerceIn(1, 99)
            return@withContext CloudBookProgressCheck(
                backendName = backendName,
                deviceName = candidate.deviceName.ifBlank { "Другое устройство" },
                resolved = resolved,
                cloudOffset = resolved.charOffset,
                cloudPage = resolved.pageIndex,
                cloudPercent = cloudPercent,
                cloudTotalChars = resolved.totalChars,
                cloudTimestamp = resolved.lastReadTime,
                cloudAnchorSnippet = candidate.anchorSnippet,
                localOffset = localBook.currentProgressChar,
                localPage = localBook.currentPageIndex,
                localPercent = localPercent,
                localTimestamp = localBook.lastReadTime,
                localAnchorSnippet = localAnchorSnippet,
                isRegression = false,
                autoApply = alternateOptions.isEmpty(),
                history = PositionHistoryManager.getHistoryForBook(context, sha1),
                alternateOptions = alternateOptions
            )
        }

        if (SyncSettingsManager.isCloudConflictDismissed(context, sha1, candidate.lastReadTime, candidate.charOffset) &&
            alternateOptions.isEmpty()
        ) {
            return@withContext null
        }

        val isRegression = BookReadingStatus.isBackwardRegression(localBook, candidate)
        val isLocalFarBehind = BookReadingStatus.isLocalFarBehindCloud(localBook, candidate)
        val isMeaningful = BookReadingStatus.isMeaningfulDivergence(localBook, candidate)
        if (!isMeaningful && !isRegression && !isLocalFarBehind && alternateOptions.isEmpty()) {
            if (pendingConflict != null) {
                PositionHistoryManager.clearPendingCloudConflict(context, sha1)
            }
            return@withContext null
        }

        val lastPushedTs = SyncSettingsManager.getLastPushedTimestamp(context, sha1)
        val isAnotherDevice = candidate.deviceId.isBlank() || candidate.deviceId != myDeviceId
        val shouldSurfaceConflict = when {
            alternateOptions.isNotEmpty() -> true
            pendingConflict != null && candidate.lastReadTime >= pendingConflict.lastReadTime -> true
            candidate.lastReadTime > localBook.lastReadTime -> true
            isLocalFarBehind && (isAnotherDevice || neverPushedHere) -> true
            isAnotherDevice && candidate.lastReadTime > lastPushedTs && (isRegression || isMeaningful) -> true
            else -> false
        }
        if (!shouldSurfaceConflict) return@withContext null

        val resolved = if (!isRegression) {
            BookReadingStatus.resolveIncomingCloudProgress(localBook, candidate)
        } else {
            null
        }
        val effectiveTotalChars = when {
            candidate.totalChars > 0 -> candidate.totalChars
            localBook.totalCharacters > 0 -> localBook.totalCharacters
            else -> maxOf(candidate.charOffset, 1000)
        }
        val cloudPercent = computeCloudPercent(localBook, candidate, localPercent)

        PositionHistoryManager.savePendingCloudConflict(
            context = context,
            sha1 = sha1,
            backendName = backendName,
            payload = candidate,
            alternateOptions = alternateOptions
        )

        CloudBookProgressCheck(
            backendName = backendName,
            deviceName = candidate.deviceName.ifBlank { "Другое устройство" },
            resolved = resolved,
            cloudOffset = candidate.charOffset,
            cloudPage = candidate.page,
            cloudPercent = cloudPercent,
            cloudTotalChars = effectiveTotalChars,
            cloudTimestamp = candidate.lastReadTime,
            cloudAnchorSnippet = candidate.anchorSnippet,
            localOffset = localBook.currentProgressChar,
            localPage = localBook.currentPageIndex,
            localPercent = localPercent,
            localTimestamp = localBook.lastReadTime,
            localAnchorSnippet = localAnchorSnippet,
            isRegression = isRegression,
            autoApply = false,
            history = PositionHistoryManager.getHistoryForBook(context, sha1),
            alternateOptions = alternateOptions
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

            val cloudManifest = run {
                var parsed: SyncManifestPayload? = null
                for (attempt in 0..1) {
                    currentCoroutineContext().ensureActive()
                    if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                    if (!backend.hasNetworkConnection(context)) break
                    val res = try {
                        kotlinx.coroutines.withTimeoutOrNull(META_STEP_TIMEOUT_MS) {
                            backend.downloadTextDetailed(context, backend.normalizePath("$syncFolder/sync_index.json"))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        CloudTextResult.Error(e)
                    }
                    when (res) {
                        null -> if (attempt == 0 && backend.hasNetworkConnection(context)) {
                            kotlinx.coroutines.delay(400L)
                            continue
                        }
                        is CloudTextResult.Found -> {
                            parsed = if (res.text.isNotBlank()) runCatching { manifestAdapter.fromJson(res.text) }.getOrNull() else null
                            break
                        }
                        is CloudTextResult.NotFound -> break
                        is CloudTextResult.Error -> {
                            if (attempt == 0 && !CloudProfileSyncHelper.isFatalAuthOrHostFailure(res.error) &&
                                CloudProfileSyncHelper.isTransientTransferError(res.error) &&
                                backend.hasNetworkConnection(context)
                            ) {
                                kotlinx.coroutines.delay(400L)
                                continue
                            }
                            break
                        }
                    }
                }
                parsed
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

            val progressItems = run {
                var list: List<ResourceItem>? = null
                for (attempt in 0..1) {
                    currentCoroutineContext().ensureActive()
                    if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                    if (!backend.hasNetworkConnection(context)) break
                    try {
                        val res = kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                            backend.listFilesFast(context, progressFolder)
                        }
                        if (res != null) {
                            list = res
                            break
                        }
                        if (attempt == 0 && backend.hasNetworkConnection(context)) {
                            kotlinx.coroutines.delay(400L)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (attempt == 0 && !CloudProfileSyncHelper.isFatalAuthOrHostFailure(e) &&
                            CloudProfileSyncHelper.isTransientTransferError(e) &&
                            backend.hasNetworkConnection(context)
                        ) {
                            kotlinx.coroutines.delay(400L)
                        } else {
                            break
                        }
                    }
                }
                list ?: emptyList()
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
                val aborted = java.util.concurrent.atomic.AtomicBoolean(false)
                val consecutiveFailures = java.util.concurrent.atomic.AtomicInteger(0)
                coroutineScope {
                    itemsToFetch.map { item ->
                        async {
                            semaphore.withPermit {
                                currentCoroutineContext().ensureActive()
                                if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                                if (aborted.get()) return@withPermit
                                val cleanPath = backend.normalizePath(item.path.ifBlank { "$progressFolder/${item.name}" })
                                for (attempt in 0..1) {
                                    currentCoroutineContext().ensureActive()
                                    if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                                    if (aborted.get() || !backend.hasNetworkConnection(context)) {
                                        if (!backend.hasNetworkConnection(context)) aborted.set(true)
                                        break
                                    }
                                    val res = try {
                                        kotlinx.coroutines.withTimeoutOrNull(META_STEP_TIMEOUT_MS) {
                                            backend.downloadTextDetailed(context, cleanPath)
                                        }
                                    } catch (e: CancellationException) {
                                        currentCoroutineContext().ensureActive()
                                        if (SyncCancellationManager.isCancelled()) throw e
                                        if (attempt == 0 && backend.hasNetworkConnection(context)) {
                                            kotlinx.coroutines.delay(400L)
                                            continue
                                        }
                                        break
                                    } catch (e: Exception) {
                                        CloudTextResult.Error(e)
                                    }
                                    when (res) {
                                        null -> {
                                            if (attempt == 0 && backend.hasNetworkConnection(context)) {
                                                kotlinx.coroutines.delay(400L)
                                                continue
                                            }
                                            if (!backend.hasNetworkConnection(context) || consecutiveFailures.incrementAndGet() >= 6) {
                                                aborted.set(true)
                                            }
                                        }
                                        is CloudTextResult.Found -> {
                                            consecutiveFailures.set(0)
                                            if (res.text.isNotBlank()) {
                                                val cloudProgress = runCatching { progressAdapter.fromJson(res.text) }.getOrNull()
                                                if (cloudProgress != null) {
                                                    cloudProgressMap.merge(cloudProgress.sha1, cloudProgress) { old, incoming ->
                                                        if (incoming.lastReadTime >= old.lastReadTime) incoming else old
                                                    }
                                                }
                                            }
                                            break
                                        }
                                        is CloudTextResult.NotFound -> {
                                            consecutiveFailures.set(0)
                                            break
                                        }
                                        is CloudTextResult.Error -> {
                                            if (CloudProfileSyncHelper.isFatalAuthOrHostFailure(res.error)) {
                                                aborted.set(true)
                                                break
                                            }
                                            if (attempt == 0 && CloudProfileSyncHelper.isTransientTransferError(res.error) && backend.hasNetworkConnection(context)) {
                                                kotlinx.coroutines.delay(400L)
                                                continue
                                            }
                                            Log.w(TAG, "Error downloading progress file ${item.name} from ${backend.displayName}: ${res.error.message}")
                                            if (!backend.hasNetworkConnection(context) || consecutiveFailures.incrementAndGet() >= 6) {
                                                aborted.set(true)
                                            }
                                            break
                                        }
                                    }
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
                if (cloudProgress.sha1 in deletedSha1s) {
                    try {
                        val fn = "${cloudProgress.title?.takeIf { it.isNotBlank() } ?: "book"}.fb2"
                        val syncKey = SyncKeyHelper.getSyncKey(fn, cloudProgress.sha1)
                        if (syncKey.isNotBlank()) {
                            backend.deleteFile(context, backend.normalizePath("$progressFolder/$syncKey.json"))
                        }
                        if (cloudProgress.sha1.isNotBlank()) {
                            backend.deleteFile(context, backend.normalizePath("$progressFolder/${cloudProgress.sha1}.json"))
                        }
                    } catch (_: Exception) {}
                    continue
                }
                val localBook = BookReadingStatus.findMatchingLocalBook(
                    cloud = cloudProgress,
                    localBooks = localBooksList,
                    bySyncKey = localBooksByKey,
                    bySha1 = localBooksBySha1,
                    dedupIndex = dedupIndex
                )
                if (localBook != null) {
                    if (cloudProgress.history.isNotEmpty()) {
                        PositionHistoryManager.mergeWithCloudHistory(context, localBook.sha1, cloudProgress.history)
                    }
                    val resolved = BookReadingStatus.resolveIncomingCloudProgress(localBook, cloudProgress)
                    if (resolved != null) {
                        database.bookDao().updateProgressAndPage(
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
                    } else if (
                        BookReadingStatus.isBackwardRegression(localBook, cloudProgress) &&
                        cloudProgress.lastReadTime > localBook.lastReadTime &&
                        !SyncSettingsManager.isCloudConflictDismissed(
                            context,
                            localBook.sha1,
                            cloudProgress.lastReadTime,
                            cloudProgress.charOffset
                        )
                    ) {
                        PositionHistoryManager.savePendingCloudConflict(
                            context = context,
                            sha1 = localBook.sha1,
                            backendName = backend.displayName,
                            payload = cloudProgress
                        )
                    }
                }
            }
            syncBookMetaWithBackend(context, backend, syncFolder)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed downloading progress from ${backend.displayName}: ${e.message}")
        }
    }

    suspend fun syncBookMetaWithBackend(
        context: Context,
        backend: SyncBackend,
        resolvedFolder: String? = null,
        targetBookSha1: String? = null,
        knownMetaRevisions: Map<String, Long> = emptyMap(),
        onMetaRevisionsUpdated: ((Map<String, Long>) -> Unit)? = null,
        onProgress: ((completed: Int, total: Int, label: String) -> Unit)? = null,
        clearDirtyFlags: Boolean = true,
        onHealthResult: ((healthy: Boolean) -> Unit)? = null
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        if (!backend.isConfigured(context) || !backend.hasNetworkConnection(context)) {
            onHealthResult?.invoke(false)
            return@withContext (0 to 0)
        }
        currentCoroutineContext().ensureActive()
        if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")

        val syncStartedAt = System.currentTimeMillis()
        val tombstoneCutoff = syncStartedAt - TOMBSTONE_RETENTION_MS
        val database = AppDatabase.getDatabase(context)
        val noteDao = database.noteDao()
        val bookmarkDao = BookmarkDatabase.getDatabase(context).bookmarkDao()

        val allBooks = runCatching { database.bookDao().getAllBooksSync() }.getOrDefault(emptyList())
        val localBooksBySha1 = HashMap<String, BookEntity>(allBooks.size)
        val localBooksByTitle = HashMap<String, BookEntity>(allBooks.size)
        val localBooksBySyncKey = HashMap<String, BookEntity>(allBooks.size)
        for (book in allBooks) {
            if (book.sha1.isNotBlank()) localBooksBySha1[book.sha1] = book
            if (book.title.isNotBlank()) {
                localBooksByTitle[book.title.trim().lowercase(java.util.Locale.ROOT)] = book
            }
            val fn = book.filePath?.let { File(it).name } ?: "${book.title}.fb2"
            val sk = SyncKeyHelper.getSyncKey(fn, book.sha1)
            if (sk.isNotBlank()) localBooksBySyncKey[sk] = book
        }

        fun resolveSyncKey(bookId: String, title: String): String {
            val matched = localBooksBySha1[bookId]
                ?: localBooksByTitle[title.trim().lowercase(java.util.Locale.ROOT)]
            val resolvedSha1 = matched?.sha1 ?: bookId
            val effectiveTitle = matched?.title?.ifBlank { title } ?: title
            val fn = matched?.filePath?.let { File(it).name } ?: "${effectiveTitle.ifBlank { "book" }}.fb2"
            return SyncKeyHelper.getSyncKey(fn, resolvedSha1)
        }

        fun resolveLocalSha1(rawBookId: String, title: String, syncKey: String): String {
            return localBooksBySha1[rawBookId]?.sha1
                ?: localBooksBySyncKey[syncKey]?.sha1
                ?: localBooksByTitle[title.trim().lowercase(java.util.Locale.ROOT)]?.sha1
                ?: rawBookId
        }

        val allLocalNotes = runCatching { noteDao.getAllNotesIncludingDeletedSync() }.getOrDefault(emptyList())
        val allLocalBookmarks = runCatching { bookmarkDao.getAllBookmarksIncludingDeletedSync() }.getOrDefault(emptyList())

        val normalizedLocalNotes = allLocalNotes.map { n ->
            val uuid = n.syncUuid.takeIf { it.isNotBlank() }
                ?: NoteManager.deterministicLegacyUuid(n.bookTitle, n.charOffset, n.selectedText, n.noteText)
            val upd = if (n.updatedAt > 0L) n.updatedAt else n.timestamp
            if (uuid != n.syncUuid || upd != n.updatedAt) {
                runCatching { noteDao.updateSyncMetadata(n.id, uuid, upd) }
                n.copy(syncUuid = uuid, updatedAt = upd)
            } else n
        }
        val normalizedLocalBookmarks = allLocalBookmarks.map { b ->
            val uuid = b.syncUuid.takeIf { it.isNotBlank() }
                ?: BookmarkSyncManager.deterministicLegacyUuid(b.bookTitle, b.charOffset, b.snippet)
            val upd = if (b.updatedAt > 0L) b.updatedAt else b.timestamp
            if (uuid != b.syncUuid || upd != b.updatedAt) {
                runCatching { bookmarkDao.updateSyncMetadata(b.id, uuid, upd) }
                b.copy(syncUuid = uuid, updatedAt = upd)
            } else b
        }

        val deletedNoteKeys = NoteManager.getDeletedKeys(context)
        val deletedBookmarkKeys = BookmarkSyncManager.getDeletedKeys(context)
        val deletedSha1s = runCatching { database.deletedBookDao().getAllDeletedSha1s().toSet() }.getOrDefault(emptySet())

        val localNotesByKey = HashMap<String, MutableList<NoteEntity>>()
        for (n in normalizedLocalNotes) {
            val sk = resolveSyncKey(n.bookId, n.bookTitle)
            if (sk.isNotBlank()) localNotesByKey.getOrPut(sk) { mutableListOf() }.add(n)
        }
        val localBookmarksByKey = HashMap<String, MutableList<BookmarkEntity>>()
        for (b in normalizedLocalBookmarks) {
            val sk = resolveSyncKey(b.bookSha1, b.bookTitle)
            if (sk.isNotBlank()) localBookmarksByKey.getOrPut(sk) { mutableListOf() }.add(b)
        }

        val folder = resolvedFolder ?: backend.resolveSyncFolder(context)
        val metaFolder = backend.normalizePath("$folder/Meta")
        val metaAdapter = YandexDiskManager.moshi.adapter(BookMetaBundlePayload::class.java)

        // One-time legacy migration from sync_notes.json & sync_bookmarks.json when running full sync
        val legacyNotesByKey = HashMap<String, MutableList<NoteSyncPayload>>()
        val legacyBookmarksByKey = HashMap<String, MutableList<BookmarkSyncPayload>>()
        var legacyMigrationAttempted = false
        var legacyDownloadError = false
        val backendUnreachable = java.util.concurrent.atomic.AtomicBoolean(false)

        suspend fun downloadTextWithRetry(remotePath: String, label: String): CloudTextResult? {
            for (attempt in 0..1) {
                currentCoroutineContext().ensureActive()
                if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                if (!backend.hasNetworkConnection(context)) {
                    backendUnreachable.set(true)
                    return null
                }
                val res = try {
                    kotlinx.coroutines.withTimeoutOrNull(META_STEP_TIMEOUT_MS) {
                        backend.downloadTextDetailed(context, remotePath)
                    }
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    if (SyncCancellationManager.isCancelled()) throw e
                    if (attempt == 0 && backend.hasNetworkConnection(context)) {
                        kotlinx.coroutines.delay(500L)
                        continue
                    }
                    return null
                } catch (e: Exception) {
                    CloudTextResult.Error(e)
                }
                when (res) {
                    null -> {
                        if (attempt == 0 && backend.hasNetworkConnection(context)) {
                            Log.w(TAG, "[${backend.displayName}] Timeout downloading $label; retrying once")
                            kotlinx.coroutines.delay(500L)
                            continue
                        }
                        return null
                    }
                    is CloudTextResult.Error -> {
                        if (CloudProfileSyncHelper.isFatalAuthOrHostFailure(res.error)) {
                            backendUnreachable.set(true)
                            return res
                        }
                        if (attempt == 0 && CloudProfileSyncHelper.isTransientTransferError(res.error) && backend.hasNetworkConnection(context)) {
                            Log.w(TAG, "[${backend.displayName}] Transient error downloading $label (${res.error.message}); retrying once")
                            kotlinx.coroutines.delay(500L)
                            continue
                        }
                        return res
                    }
                    else -> return res
                }
            }
            return null
        }

        if (targetBookSha1 == null && !SyncSettingsManager.isLegacyMetaMigrated(context, backend.provider, folder)) {
            legacyMigrationAttempted = true
            val legacyNotesAdapter = YandexDiskManager.moshi.adapter(SyncNotesBundlePayload::class.java)
            val legacyNotesRes = downloadTextWithRetry(
                backend.normalizePath("$folder/sync_notes.json"),
                "legacy sync_notes.json"
            )
            when (legacyNotesRes) {
                null -> {
                    Log.w(TAG, "[${backend.displayName}] Timeout reading legacy sync_notes.json after retry")
                    legacyDownloadError = true
                    if (!backend.hasNetworkConnection(context)) backendUnreachable.set(true)
                }
                is CloudTextResult.Found -> {
                    val items = runCatching { legacyNotesAdapter.fromJson(legacyNotesRes.text)?.notes.orEmpty() }
                        .getOrElse { emptyList() }
                    for (item in items) {
                        val sk = item.syncKey.ifBlank { resolveSyncKey(item.bookId, item.bookTitle) }
                        if (sk.isBlank()) continue
                        val uuid = item.syncUuid.ifBlank {
                            NoteManager.deterministicLegacyUuid(item.bookTitle, item.charOffset, item.selectedText, item.noteText)
                        }
                        val delKey = NoteManager.buildSyncKey(item.bookTitle, item.charOffset, item.selectedText, item.noteText)
                        val converted = item.copy(
                            syncKey = sk,
                            syncUuid = uuid,
                            updatedAt = maxOf(item.updatedAt, item.timestamp),
                            isDeleted = item.isDeleted || (delKey in deletedNoteKeys)
                        )
                        legacyNotesByKey.getOrPut(sk) { mutableListOf() }.add(converted)
                    }
                }
                is CloudTextResult.NotFound -> Unit
                is CloudTextResult.Error -> {
                    legacyDownloadError = true
                    if (CloudProfileSyncHelper.isFatalAuthOrHostFailure(legacyNotesRes.error) || !backend.hasNetworkConnection(context)) {
                        backendUnreachable.set(true)
                    }
                }
            }

            if (!backendUnreachable.get()) {
                val legacyBookmarksAdapter = YandexDiskManager.moshi.adapter(SyncBookmarksBundlePayload::class.java)
                val legacyBookmarksRes = downloadTextWithRetry(
                    backend.normalizePath("$folder/sync_bookmarks.json"),
                    "legacy sync_bookmarks.json"
                )
                when (legacyBookmarksRes) {
                    null -> {
                        Log.w(TAG, "[${backend.displayName}] Timeout reading legacy sync_bookmarks.json after retry")
                        legacyDownloadError = true
                        if (!backend.hasNetworkConnection(context)) backendUnreachable.set(true)
                    }
                    is CloudTextResult.Found -> {
                        val items = runCatching { legacyBookmarksAdapter.fromJson(legacyBookmarksRes.text)?.bookmarks.orEmpty() }
                            .getOrElse { emptyList() }
                        for (item in items) {
                            val sk = item.syncKey.ifBlank { resolveSyncKey(item.bookSha1, item.bookTitle) }
                            if (sk.isBlank()) continue
                            val uuid = item.syncUuid.ifBlank {
                                BookmarkSyncManager.deterministicLegacyUuid(item.bookTitle, item.charOffset, item.snippet)
                            }
                            val delKey = BookmarkSyncManager.buildSyncKey(item.bookTitle, item.charOffset, item.snippet)
                            val converted = item.copy(
                                syncKey = sk,
                                syncUuid = uuid,
                                updatedAt = maxOf(item.updatedAt, item.timestamp),
                                isDeleted = item.isDeleted || (delKey in deletedBookmarkKeys)
                            )
                            legacyBookmarksByKey.getOrPut(sk) { mutableListOf() }.add(converted)
                        }
                    }
                    is CloudTextResult.NotFound -> Unit
                    is CloudTextResult.Error -> {
                        legacyDownloadError = true
                        if (CloudProfileSyncHelper.isFatalAuthOrHostFailure(legacyBookmarksRes.error) || !backend.hasNetworkConnection(context)) {
                            backendUnreachable.set(true)
                        }
                    }
                }
            }
        }

        val dirtyMetaIds = SyncOutboxManager.getDirtyMetaBookIds(context)
        val notesDirtyGlobal = SyncOutboxManager.isNotesDirty(context) && dirtyMetaIds.isEmpty()
        val bookmarksDirtyGlobal = SyncOutboxManager.isBookmarksDirty(context) && dirtyMetaIds.isEmpty()

        val remoteMetaByKey = HashMap<String, ResourceItem>()
        val candidateKeys = LinkedHashSet<String>()
        var listFailed = false

        if (!targetBookSha1.isNullOrBlank()) {
            val targetTitle = localBooksBySha1[targetBookSha1]?.title.orEmpty()
            val targetKey = resolveSyncKey(targetBookSha1, targetTitle)
            if (targetKey.isNotBlank()) candidateKeys.add(targetKey)
        } else if (!backendUnreachable.get()) {
            val remoteFiles = run {
                var resultList: List<ResourceItem>? = null
                for (attempt in 0..1) {
                    currentCoroutineContext().ensureActive()
                    if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                    if (!backend.hasNetworkConnection(context)) {
                        listFailed = true
                        backendUnreachable.set(true)
                        break
                    }
                    try {
                        val fetched = kotlinx.coroutines.withTimeoutOrNull(META_STEP_TIMEOUT_MS) {
                            backend.listFilesFast(context, metaFolder)
                        }
                        if (fetched != null) {
                            resultList = fetched
                            break
                        }
                        if (attempt == 0 && backend.hasNetworkConnection(context)) {
                            Log.w(TAG, "[${backend.displayName}] Timeout listing Meta/; retrying once")
                            kotlinx.coroutines.delay(500L)
                        } else {
                            Log.w(TAG, "[${backend.displayName}] Timeout listing Meta/ after retry")
                            listFailed = true
                            if (!backend.hasNetworkConnection(context)) backendUnreachable.set(true)
                        }
                    } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        if (SyncCancellationManager.isCancelled()) throw e
                        listFailed = true
                        if (!backend.hasNetworkConnection(context)) backendUnreachable.set(true)
                        break
                    } catch (e: Exception) {
                        if (CloudProfileSyncHelper.isFatalAuthOrHostFailure(e)) {
                            Log.w(TAG, "[${backend.displayName}] Fatal error listing Meta/: ${e.message}")
                            listFailed = true
                            backendUnreachable.set(true)
                            break
                        }
                        if (attempt == 0 && CloudProfileSyncHelper.isTransientTransferError(e) && backend.hasNetworkConnection(context)) {
                            Log.w(TAG, "[${backend.displayName}] Transient error listing Meta/ (${e.message}); retrying once")
                            kotlinx.coroutines.delay(500L)
                        } else {
                            Log.w(TAG, "[${backend.displayName}] Failed listing Meta/: ${e.message}")
                            listFailed = true
                            if (!backend.hasNetworkConnection(context)) backendUnreachable.set(true)
                            break
                        }
                    }
                }
                resultList ?: emptyList()
            }
            for (item in remoteFiles) {
                if (item.name.endsWith(".json", ignoreCase = true)) {
                    val key = item.name.removeSuffix(".json")
                    if (key.isNotBlank()) {
                        remoteMetaByKey[key] = item
                        candidateKeys.add(key)
                    }
                }
            }
            candidateKeys.addAll(localNotesByKey.keys)
            candidateKeys.addAll(localBookmarksByKey.keys)
            candidateKeys.addAll(legacyNotesByKey.keys)
            candidateKeys.addAll(legacyBookmarksByKey.keys)
        }

        if (backendUnreachable.get()) {
            Log.w(TAG, "[${backend.displayName}] Meta sync aborted early (backend unreachable); keeping dirty flags")
            onHealthResult?.invoke(false)
            return@withContext (0 to 0)
        }

        if (candidateKeys.isEmpty()) {
            val emptyHealthy = !listFailed && !legacyDownloadError
            if (targetBookSha1 == null && legacyMigrationAttempted && emptyHealthy) {
                SyncSettingsManager.markLegacyMetaMigrated(context, backend.provider, folder)
            }
            if (emptyHealthy && clearDirtyFlags) {
                if (targetBookSha1 == null) {
                    SyncOutboxManager.markNotesSynced(context, syncStartedAt)
                    SyncOutboxManager.markBookmarksSynced(context, syncStartedAt)
                } else {
                    SyncOutboxManager.markBookMetaSynced(context, targetBookSha1, syncStartedAt)
                }
            }
            onHealthResult?.invoke(emptyHealthy)
            return@withContext (0 to 0)
        }

        val keysToProcess = ArrayList<String>(candidateKeys.size)
        val resultingRevisions = LinkedHashMap<String, Long>(knownMetaRevisions)

        for (sk in candidateKeys) {
            val localNotes = localNotesByKey[sk].orEmpty()
            val localBms = localBookmarksByKey[sk].orEmpty()
            val isBookDirty = !targetBookSha1.isNullOrBlank() ||
                localNotes.any { it.bookId in dirtyMetaIds } ||
                localBms.any { it.bookSha1 in dirtyMetaIds } ||
                (notesDirtyGlobal && localNotes.isNotEmpty()) ||
                (bookmarksDirtyGlobal && localBms.isNotEmpty()) ||
                legacyNotesByKey.containsKey(sk) ||
                legacyBookmarksByKey.containsKey(sk) ||
                !remoteMetaByKey.containsKey(sk)
            val remoteItem = remoteMetaByKey[sk]
            val remoteModifiedMs = parseRemoteTimestamp(remoteItem?.modified)
            val knownRev = knownMetaRevisions[sk] ?: 0L

            if (targetBookSha1 == null && !isBookDirty && remoteItem != null &&
                knownRev > 0L && remoteModifiedMs > 0L && remoteModifiedMs <= knownRev
            ) {
                resultingRevisions[sk] = knownRev
            } else {
                keysToProcess.add(sk)
            }
        }

        val downloadedBundles = ConcurrentHashMap<String, BookMetaBundlePayload?>()
        val downloadErrors = ConcurrentHashMap<String, Boolean>()
        if (keysToProcess.isNotEmpty()) {
            val totalMeta = keysToProcess.size
            val doneCounter = java.util.concurrent.atomic.AtomicInteger(0)
            val consecutiveMetaDlFailures = java.util.concurrent.atomic.AtomicInteger(0)
            onProgress?.invoke(0, totalMeta, "Заметки и закладки")
            val sem = Semaphore(4)
            coroutineScope {
                keysToProcess.map { sk ->
                    async {
                        sem.withPermit {
                            currentCoroutineContext().ensureActive()
                            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                            if (backendUnreachable.get()) {
                                downloadErrors[sk] = true
                                val done = doneCounter.incrementAndGet()
                                onProgress?.invoke(done, totalMeta, "Пропуск заметок")
                                return@withPermit
                            }
                            val shaFromKey = if (sk.contains("_")) sk.substringAfterLast("_") else sk
                            if (shaFromKey in deletedSha1s || sk in deletedSha1s) {
                                val remotePath = backend.normalizePath("$metaFolder/$sk.json")
                                runCatching { backend.deleteFile(context, remotePath) }
                                val done = doneCounter.incrementAndGet()
                                onProgress?.invoke(done, totalMeta, "Удаление заметок")
                                return@withPermit
                            }
                            val remotePath = backend.normalizePath("$metaFolder/$sk.json")
                            val outcome = downloadTextWithRetry(remotePath, "Meta $sk")
                            when (outcome) {
                                null -> {
                                    val streak = consecutiveMetaDlFailures.incrementAndGet()
                                    Log.w(TAG, "Timeout downloading Meta $sk on ${backend.displayName} after retry (streak=$streak)")
                                    downloadErrors[sk] = true
                                    if (!backend.hasNetworkConnection(context) || streak >= 4) {
                                        Log.w(TAG, "Aborting remaining meta downloads after $streak consecutive failures")
                                        backendUnreachable.set(true)
                                    }
                                }
                                is CloudTextResult.Found -> {
                                    consecutiveMetaDlFailures.set(0)
                                    if (outcome.text.isBlank()) {
                                        downloadedBundles[sk] = null
                                    } else {
                                        try {
                                            downloadedBundles[sk] = metaAdapter.fromJson(outcome.text)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            Log.w(TAG, "Corrupt Meta JSON $sk on ${backend.displayName}: ${e.message}")
                                            downloadErrors[sk] = true
                                        }
                                    }
                                }
                                is CloudTextResult.NotFound -> {
                                    consecutiveMetaDlFailures.set(0)
                                    downloadedBundles[sk] = null
                                }
                                is CloudTextResult.Error -> {
                                    val streak = consecutiveMetaDlFailures.incrementAndGet()
                                    Log.w(TAG, "Error downloading Meta $sk on ${backend.displayName} (streak=$streak): ${outcome.error.message}")
                                    downloadErrors[sk] = true
                                    if (CloudProfileSyncHelper.isFatalAuthOrHostFailure(outcome.error) ||
                                        !backend.hasNetworkConnection(context) ||
                                        streak >= 4
                                    ) {
                                        backendUnreachable.set(true)
                                    }
                                }
                            }
                            val done = doneCounter.incrementAndGet()
                            onProgress?.invoke(done, totalMeta, "Заметки и закладки")
                        }
                    }
                }.awaitAll()
            }
        }

        val notesToUpsert = mutableListOf<NoteEntity>()
        val bookmarksToUpsert = mutableListOf<BookmarkEntity>()
        var downloadedCount = 0
        var uploadedCount = 0
        var ensuredMetaDir = false
        var uploadFailed = false

        var consecutiveMetaUploadFailures = 0

        for (sk in keysToProcess) {
            if (downloadErrors[sk] == true) continue
            currentCoroutineContext().ensureActive()
            if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")

            val remoteBundle = downloadedBundles[sk]
            val localNotes = localNotesByKey[sk].orEmpty()
            val localBookmarks = localBookmarksByKey[sk].orEmpty()
            val legacyNotes = legacyNotesByKey[sk].orEmpty()
            val legacyBookmarks = legacyBookmarksByKey[sk].orEmpty()

            if (remoteBundle == null && localNotes.isEmpty() && localBookmarks.isEmpty() &&
                legacyNotes.isEmpty() && legacyBookmarks.isEmpty()
            ) {
                continue
            }

            // 1) Deduplicate incoming remote + legacy notes for this book
            val incomingNotesByUuid = LinkedHashMap<String, NoteSyncPayload>()
            for (r in (remoteBundle?.notes.orEmpty() + legacyNotes)) {
                val rUuid = r.syncUuid.ifBlank {
                    NoteManager.deterministicLegacyUuid(r.bookTitle, r.charOffset, r.selectedText, r.noteText)
                }
                val rUpd = maxOf(r.updatedAt, r.timestamp)
                val delKey = NoteManager.buildSyncKey(r.bookTitle, r.charOffset, r.selectedText, r.noteText)
                val normalized = r.copy(
                    syncKey = sk,
                    syncUuid = rUuid,
                    updatedAt = rUpd,
                    isDeleted = r.isDeleted || (!r.isDeleted && r.syncUuid.isBlank() && delKey in deletedNoteKeys)
                )
                val prev = incomingNotesByUuid[rUuid]
                if (prev == null || normalized.updatedAt > prev.updatedAt || (normalized.isDeleted && !prev.isDeleted && normalized.updatedAt >= prev.updatedAt)) {
                    incomingNotesByUuid[rUuid] = normalized
                }
            }

            // 2) Merge notes with local DB
            val localNoteByUuid = HashMap<String, NoteEntity>(localNotes.size)
            val localNoteByLegacyUuid = HashMap<String, NoteEntity>(localNotes.size)
            val localNoteByIdentity = HashMap<String, NoteEntity>(localNotes.size)
            for (ln in localNotes) {
                localNoteByUuid[ln.syncUuid] = ln
                localNoteByLegacyUuid[NoteManager.deterministicLegacyUuid(ln.bookTitle, ln.charOffset, ln.selectedText, ln.noteText)] = ln
                localNoteByIdentity[NoteManager.buildContentIdentityKey(ln.bookTitle, ln.charOffset, ln.selectedText, ln.noteText)] = ln
            }

            val mergedNoteMap = LinkedHashMap<String, NoteSyncPayload>()
            val consumedLocalNoteUuids = HashSet<String>()
            var bookNeedsUpload = legacyNotes.isNotEmpty() || legacyBookmarks.isNotEmpty()

            for ((rUuid, r) in incomingNotesByUuid) {
                val rLegacyUuid = NoteManager.deterministicLegacyUuid(r.bookTitle, r.charOffset, r.selectedText, r.noteText)
                val rIdentity = NoteManager.buildContentIdentityKey(r.bookTitle, r.charOffset, r.selectedText, r.noteText)
                val matchedLocal = localNoteByUuid[rUuid]
                    ?: localNoteByLegacyUuid[rUuid]
                    ?: localNoteByUuid[rLegacyUuid]
                    ?: localNoteByIdentity[rIdentity]

                if (matchedLocal == null) {
                    if (!r.isDeleted) {
                        val resolvedBookId = resolveLocalSha1(r.bookId, r.bookTitle, sk)
                        notesToUpsert.add(
                            NoteEntity(
                                bookId = resolvedBookId,
                                bookTitle = r.bookTitle,
                                selectedText = r.selectedText,
                                noteText = r.noteText,
                                charOffset = r.charOffset,
                                timestamp = r.timestamp,
                                locatorJson = r.locatorJson,
                                color = r.color,
                                syncUuid = rUuid,
                                updatedAt = maxOf(r.updatedAt, r.timestamp),
                                isDeleted = false,
                                anchorSnippet = r.anchorSnippet
                            )
                        )
                        downloadedCount++
                        mergedNoteMap[rUuid] = r
                    } else if (r.updatedAt >= tombstoneCutoff) {
                        mergedNoteMap[rUuid] = r
                    } else {
                        bookNeedsUpload = true
                    }
                } else {
                    consumedLocalNoteUuids.add(matchedLocal.syncUuid)
                    val localUpd = maxOf(matchedLocal.updatedAt, matchedLocal.timestamp)
                    val remoteUpd = maxOf(r.updatedAt, r.timestamp)
                    val canonicalUuid = if (matchedLocal.syncUuid == rUuid) {
                        rUuid
                    } else if (r.syncUuid.isNotBlank() && (remoteUpd >= localUpd || matchedLocal.syncUuid.isBlank())) {
                        r.syncUuid
                    } else {
                        matchedLocal.syncUuid
                    }
                    if (canonicalUuid != matchedLocal.syncUuid || canonicalUuid != rUuid) {
                        bookNeedsUpload = true
                    }

                    val remoteWins = remoteUpd > localUpd ||
                        (remoteUpd == localUpd && r.isDeleted && !matchedLocal.isDeleted)

                    if (remoteWins) {
                        if (!r.isDeleted || !matchedLocal.isDeleted || matchedLocal.syncUuid != canonicalUuid) {
                            notesToUpsert.add(
                                matchedLocal.copy(
                                    selectedText = r.selectedText.ifBlank { matchedLocal.selectedText },
                                    noteText = r.noteText,
                                    charOffset = r.charOffset,
                                    timestamp = r.timestamp,
                                    locatorJson = r.locatorJson ?: matchedLocal.locatorJson,
                                    color = r.color,
                                    syncUuid = canonicalUuid,
                                    updatedAt = remoteUpd,
                                    isDeleted = r.isDeleted,
                                    anchorSnippet = r.anchorSnippet.ifBlank { matchedLocal.anchorSnippet }
                                )
                            )
                            if (!r.isDeleted && matchedLocal.isDeleted) downloadedCount++
                        }
                        if (!r.isDeleted || remoteUpd >= tombstoneCutoff) {
                            mergedNoteMap[canonicalUuid] = r.copy(syncUuid = canonicalUuid, updatedAt = remoteUpd)
                        }
                    } else {
                        if (matchedLocal.syncUuid != canonicalUuid) {
                            notesToUpsert.add(matchedLocal.copy(syncUuid = canonicalUuid))
                        }
                        if (localUpd > remoteUpd || matchedLocal.isDeleted != r.isDeleted ||
                            matchedLocal.noteText != r.noteText || matchedLocal.color != r.color ||
                            r.syncUuid.isBlank()
                        ) {
                            bookNeedsUpload = true
                        }
                        if (!matchedLocal.isDeleted || localUpd >= tombstoneCutoff) {
                            mergedNoteMap[canonicalUuid] = NoteSyncPayload(
                                syncKey = sk,
                                bookId = matchedLocal.bookId,
                                bookTitle = matchedLocal.bookTitle,
                                selectedText = matchedLocal.selectedText,
                                noteText = matchedLocal.noteText,
                                charOffset = matchedLocal.charOffset,
                                timestamp = matchedLocal.timestamp,
                                locatorJson = matchedLocal.locatorJson,
                                color = matchedLocal.color,
                                syncUuid = canonicalUuid,
                                updatedAt = localUpd,
                                isDeleted = matchedLocal.isDeleted,
                                anchorSnippet = matchedLocal.anchorSnippet
                            )
                        }
                    }
                }
            }

            for (ln in localNotes) {
                if (ln.syncUuid in consumedLocalNoteUuids) continue
                val localUpd = maxOf(ln.updatedAt, ln.timestamp)
                if (ln.isDeleted && localUpd < tombstoneCutoff) continue
                bookNeedsUpload = true
                uploadedCount++
                mergedNoteMap[ln.syncUuid] = NoteSyncPayload(
                    syncKey = sk,
                    bookId = ln.bookId,
                    bookTitle = ln.bookTitle,
                    selectedText = ln.selectedText,
                    noteText = ln.noteText,
                    charOffset = ln.charOffset,
                    timestamp = ln.timestamp,
                    locatorJson = ln.locatorJson,
                    color = ln.color,
                    syncUuid = ln.syncUuid,
                    updatedAt = localUpd,
                    isDeleted = ln.isDeleted,
                    anchorSnippet = ln.anchorSnippet
                )
            }

            // 3) Deduplicate incoming remote + legacy bookmarks for this book
            val incomingBmsByUuid = LinkedHashMap<String, BookmarkSyncPayload>()
            for (r in (remoteBundle?.bookmarks.orEmpty() + legacyBookmarks)) {
                val rUuid = r.syncUuid.ifBlank {
                    BookmarkSyncManager.deterministicLegacyUuid(r.bookTitle, r.charOffset, r.snippet)
                }
                val rUpd = maxOf(r.updatedAt, r.timestamp)
                val delKey = BookmarkSyncManager.buildSyncKey(r.bookTitle, r.charOffset, r.snippet)
                val normalized = r.copy(
                    syncKey = sk,
                    syncUuid = rUuid,
                    updatedAt = rUpd,
                    isDeleted = r.isDeleted || (!r.isDeleted && r.syncUuid.isBlank() && delKey in deletedBookmarkKeys)
                )
                val prev = incomingBmsByUuid[rUuid]
                if (prev == null || normalized.updatedAt > prev.updatedAt || (normalized.isDeleted && !prev.isDeleted && normalized.updatedAt >= prev.updatedAt)) {
                    incomingBmsByUuid[rUuid] = normalized
                }
            }

            val localBmByUuid = HashMap<String, BookmarkEntity>(localBookmarks.size)
            val localBmByLegacyUuid = HashMap<String, BookmarkEntity>(localBookmarks.size)
            val localBmByIdentity = HashMap<String, BookmarkEntity>(localBookmarks.size)
            for (lb in localBookmarks) {
                localBmByUuid[lb.syncUuid] = lb
                localBmByLegacyUuid[BookmarkSyncManager.deterministicLegacyUuid(lb.bookTitle, lb.charOffset, lb.snippet)] = lb
                localBmByIdentity[BookmarkSyncManager.buildSyncKey(lb.bookTitle, lb.charOffset, lb.snippet)] = lb
            }

            val mergedBmMap = LinkedHashMap<String, BookmarkSyncPayload>()
            val consumedLocalBmUuids = HashSet<String>()

            for ((rUuid, r) in incomingBmsByUuid) {
                val rLegacyUuid = BookmarkSyncManager.deterministicLegacyUuid(r.bookTitle, r.charOffset, r.snippet)
                val rIdentity = BookmarkSyncManager.buildSyncKey(r.bookTitle, r.charOffset, r.snippet)
                val matchedLocal = localBmByUuid[rUuid]
                    ?: localBmByLegacyUuid[rUuid]
                    ?: localBmByUuid[rLegacyUuid]
                    ?: localBmByIdentity[rIdentity]

                if (matchedLocal == null) {
                    if (!r.isDeleted) {
                        val resolvedBookSha1 = resolveLocalSha1(r.bookSha1, r.bookTitle, sk)
                        bookmarksToUpsert.add(
                            BookmarkEntity(
                                bookSha1 = resolvedBookSha1,
                                bookTitle = r.bookTitle,
                                charOffset = r.charOffset,
                                pageIndex = r.pageIndex,
                                snippet = r.snippet,
                                timestamp = r.timestamp,
                                syncUuid = rUuid,
                                updatedAt = maxOf(r.updatedAt, r.timestamp),
                                isDeleted = false,
                                anchorSnippet = r.anchorSnippet
                            )
                        )
                        downloadedCount++
                        mergedBmMap[rUuid] = r
                    } else if (r.updatedAt >= tombstoneCutoff) {
                        mergedBmMap[rUuid] = r
                    } else {
                        bookNeedsUpload = true
                    }
                } else {
                    consumedLocalBmUuids.add(matchedLocal.syncUuid)
                    val localUpd = maxOf(matchedLocal.updatedAt, matchedLocal.timestamp)
                    val remoteUpd = maxOf(r.updatedAt, r.timestamp)
                    val canonicalUuid = if (matchedLocal.syncUuid == rUuid) {
                        rUuid
                    } else if (r.syncUuid.isNotBlank() && (remoteUpd >= localUpd || matchedLocal.syncUuid.isBlank())) {
                        r.syncUuid
                    } else {
                        matchedLocal.syncUuid
                    }
                    if (canonicalUuid != matchedLocal.syncUuid || canonicalUuid != rUuid) {
                        bookNeedsUpload = true
                    }

                    val remoteWins = remoteUpd > localUpd ||
                        (remoteUpd == localUpd && r.isDeleted && !matchedLocal.isDeleted)

                    if (remoteWins) {
                        if (!r.isDeleted || !matchedLocal.isDeleted || matchedLocal.syncUuid != canonicalUuid) {
                            bookmarksToUpsert.add(
                                matchedLocal.copy(
                                    charOffset = r.charOffset,
                                    pageIndex = r.pageIndex,
                                    snippet = r.snippet.ifBlank { matchedLocal.snippet },
                                    timestamp = r.timestamp,
                                    syncUuid = canonicalUuid,
                                    updatedAt = remoteUpd,
                                    isDeleted = r.isDeleted,
                                    anchorSnippet = r.anchorSnippet.ifBlank { matchedLocal.anchorSnippet }
                                )
                            )
                            if (!r.isDeleted && matchedLocal.isDeleted) downloadedCount++
                        }
                        if (!r.isDeleted || remoteUpd >= tombstoneCutoff) {
                            mergedBmMap[canonicalUuid] = r.copy(syncUuid = canonicalUuid, updatedAt = remoteUpd)
                        }
                    } else {
                        if (matchedLocal.syncUuid != canonicalUuid) {
                            bookmarksToUpsert.add(matchedLocal.copy(syncUuid = canonicalUuid))
                        }
                        if (localUpd > remoteUpd || matchedLocal.isDeleted != r.isDeleted ||
                            matchedLocal.snippet != r.snippet || r.syncUuid.isBlank()
                        ) {
                            bookNeedsUpload = true
                        }
                        if (!matchedLocal.isDeleted || localUpd >= tombstoneCutoff) {
                            mergedBmMap[canonicalUuid] = BookmarkSyncPayload(
                                syncKey = sk,
                                bookSha1 = matchedLocal.bookSha1,
                                bookTitle = matchedLocal.bookTitle,
                                charOffset = matchedLocal.charOffset,
                                pageIndex = matchedLocal.pageIndex,
                                snippet = matchedLocal.snippet,
                                timestamp = matchedLocal.timestamp,
                                syncUuid = canonicalUuid,
                                updatedAt = localUpd,
                                isDeleted = matchedLocal.isDeleted,
                                anchorSnippet = matchedLocal.anchorSnippet
                            )
                        }
                    }
                }
            }

            for (lb in localBookmarks) {
                if (lb.syncUuid in consumedLocalBmUuids) continue
                val localUpd = maxOf(lb.updatedAt, lb.timestamp)
                if (lb.isDeleted && localUpd < tombstoneCutoff) continue
                bookNeedsUpload = true
                uploadedCount++
                mergedBmMap[lb.syncUuid] = BookmarkSyncPayload(
                    syncKey = sk,
                    bookSha1 = lb.bookSha1,
                    bookTitle = lb.bookTitle,
                    charOffset = lb.charOffset,
                    pageIndex = lb.pageIndex,
                    snippet = lb.snippet,
                    timestamp = lb.timestamp,
                    syncUuid = lb.syncUuid,
                    updatedAt = localUpd,
                    isDeleted = lb.isDeleted,
                    anchorSnippet = lb.anchorSnippet
                )
            }

            val remoteItemMod = parseRemoteTimestamp(remoteMetaByKey[sk]?.modified)
            val currentRemoteRev = maxOf(remoteItemMod, remoteBundle?.lastUpdated ?: 0L)

            if (bookNeedsUpload || (remoteBundle == null && (mergedNoteMap.isNotEmpty() || mergedBmMap.isNotEmpty()))) {
                if (backendUnreachable.get()) {
                    uploadFailed = true
                    continue
                }
                if (!ensuredMetaDir) {
                    var dirOk = false
                    for (attempt in 0..1) {
                        currentCoroutineContext().ensureActive()
                        if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                        if (!backend.hasNetworkConnection(context)) break
                        val stepOk = try {
                            kotlinx.coroutines.withTimeoutOrNull(META_STEP_TIMEOUT_MS) {
                                backend.ensureDirectory(context, folder)
                                backend.ensureDirectory(context, metaFolder)
                                true
                            } == true
                        } catch (e: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            if (SyncCancellationManager.isCancelled()) throw e
                            false
                        } catch (e: Exception) {
                            Log.w(TAG, "[${backend.displayName}] ensureDirectory($metaFolder) failed: ${e.message}")
                            if (CloudProfileSyncHelper.isFatalAuthOrHostFailure(e)) break
                            false
                        }
                        if (stepOk) {
                            dirOk = true
                            break
                        }
                        if (attempt == 0 && backend.hasNetworkConnection(context)) {
                            kotlinx.coroutines.delay(500L)
                        }
                    }
                    if (!dirOk) {
                        backendUnreachable.set(true)
                        uploadFailed = true
                        continue
                    }
                    ensuredMetaDir = true
                }
                val sampleBookSha1 = localNotes.firstOrNull()?.bookId
                    ?: localBookmarks.firstOrNull()?.bookSha1
                    ?: localBooksBySyncKey[sk]?.sha1
                    ?: remoteBundle?.bookSha1.orEmpty()
                val sampleTitle = localNotes.firstOrNull()?.bookTitle
                    ?: localBookmarks.firstOrNull()?.bookTitle
                    ?: localBooksBySyncKey[sk]?.title
                    ?: remoteBundle?.bookTitle.orEmpty()
                val now = System.currentTimeMillis()
                val bundle = BookMetaBundlePayload(
                    version = 2,
                    syncKey = sk,
                    bookSha1 = sampleBookSha1,
                    bookTitle = sampleTitle,
                    lastUpdated = now,
                    notes = mergedNoteMap.values.sortedBy { it.charOffset },
                    bookmarks = mergedBmMap.values.sortedBy { it.charOffset }
                )
                val metaJson = metaAdapter.toJson(bundle)
                val remoteMetaPath = backend.normalizePath("$metaFolder/$sk.json")
                var uploaded = false
                var fatalUploadErr = false
                for (attempt in 0..1) {
                    currentCoroutineContext().ensureActive()
                    if (SyncCancellationManager.isCancelled()) throw CancellationException("Синхронизация отменена")
                    if (!backend.hasNetworkConnection(context)) {
                        fatalUploadErr = true
                        break
                    }
                    val stepOk = try {
                        kotlinx.coroutines.withTimeoutOrNull(META_STEP_TIMEOUT_MS) {
                            backend.uploadJson(context, remoteMetaPath, metaJson)
                        } == true
                    } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        if (SyncCancellationManager.isCancelled()) throw e
                        false
                    } catch (e: Exception) {
                        Log.w(TAG, "[${backend.displayName}] Upload failed for Meta $sk: ${e.message}")
                        if (CloudProfileSyncHelper.isFatalAuthOrHostFailure(e)) {
                            fatalUploadErr = true
                        }
                        false
                    }
                    if (stepOk) {
                        uploaded = true
                        break
                    }
                    if (fatalUploadErr) break
                    if (attempt == 0 && backend.hasNetworkConnection(context)) {
                        kotlinx.coroutines.delay(500L)
                    }
                }
                if (uploaded) {
                    consecutiveMetaUploadFailures = 0
                    resultingRevisions[sk] = now
                } else {
                    uploadFailed = true
                    consecutiveMetaUploadFailures++
                    if (fatalUploadErr || !backend.hasNetworkConnection(context) || consecutiveMetaUploadFailures >= 3) {
                        backendUnreachable.set(true)
                    }
                }
            } else if (currentRemoteRev > 0L) {
                resultingRevisions[sk] = currentRemoteRev
            }
        }

        if (notesToUpsert.isNotEmpty()) {
            noteDao.insertNotes(notesToUpsert)
        }
        if (bookmarksToUpsert.isNotEmpty()) {
            bookmarkDao.insertBookmarks(bookmarksToUpsert)
        }
        runCatching { noteDao.purgeOldDeletedNotes(tombstoneCutoff) }
        runCatching { bookmarkDao.purgeOldDeletedBookmarks(tombstoneCutoff) }

        val metaFullyHealthy = !backendUnreachable.get() && !listFailed && !legacyDownloadError && downloadErrors.isEmpty() && !uploadFailed
        if (targetBookSha1 == null && legacyMigrationAttempted && !legacyDownloadError && !backendUnreachable.get() && !uploadFailed && downloadErrors.isEmpty()) {
            SyncSettingsManager.markLegacyMetaMigrated(context, backend.provider, folder)
        }
        if (targetBookSha1 == null) {
            onMetaRevisionsUpdated?.invoke(resultingRevisions)
            if (metaFullyHealthy) {
                if (clearDirtyFlags) {
                    SyncOutboxManager.markNotesSynced(context, syncStartedAt)
                    SyncOutboxManager.markBookmarksSynced(context, syncStartedAt)
                }
            } else {
                Log.w(
                    TAG,
                    "[${backend.displayName}] Keeping notes/bookmarks dirty flags (unreachable=${backendUnreachable.get()}, listFailed=$listFailed, dlErrors=${downloadErrors.size}, uploadFailed=$uploadFailed)"
                )
            }
        } else if (metaFullyHealthy && clearDirtyFlags) {
            SyncOutboxManager.markBookMetaSynced(context, targetBookSha1, syncStartedAt)
        }
        onHealthResult?.invoke(metaFullyHealthy)

        Log.d(
            TAG,
            "[${backend.displayName}] BookMeta synced (${keysToProcess.size} books): downloaded=$downloadedCount, uploaded=$uploadedCount, healthy=$metaFullyHealthy"
        )
        downloadedCount to uploadedCount
    }

    suspend fun syncNotesWithBackend(
        context: Context,
        backend: SyncBackend,
        resolvedFolder: String? = null,
        targetBookSha1: String? = null
    ): Pair<Int, Int> = syncBookMetaWithBackend(
        context = context,
        backend = backend,
        resolvedFolder = resolvedFolder,
        targetBookSha1 = targetBookSha1
    )

    suspend fun syncBookmarksWithBackend(
        context: Context,
        backend: SyncBackend,
        resolvedFolder: String? = null,
        targetBookSha1: String? = null
    ): Pair<Int, Int> = syncBookMetaWithBackend(
        context = context,
        backend = backend,
        resolvedFolder = resolvedFolder,
        targetBookSha1 = targetBookSha1
    )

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
